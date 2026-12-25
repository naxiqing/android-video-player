package com.videoplayer.local

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.AspectRatioFrameLayout
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.videoplayer.local.databinding.ActivityPlayerBinding
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

class PlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlayerBinding
    private lateinit var player: Player
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }

    private var playlist: List<VideoItem> = emptyList()
    private var controlsVisible = true
    private var isScrubbing = false
    private var playbackSpeed = 1f
    private var resizeModeIndex = 0
    private var activeUri: Uri? = null
    private var lastPosition = 0L

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* 未授权时仍可播放，只是不显示媒体通知 */ }

    private val subtitleByIndex = HashMap<Int, Uri?>()
    private val subtitleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val uri = result.data?.data ?: return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
        applySubtitle(uri)
    }

    private var lastTapTime = 0L
    private var pendingSingleTap = false
    private val singleTapRunnable = Runnable {
        pendingSingleTap = false
        if (controlsVisible) setControlsVisible(false) else showControls()
    }

    private var gestureMode = GESTURE_NONE
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var gestureStartValue = 0f
    private var touchStartedOnControls = false
    private var touchSlop = 16f
    private var rootWidth = 0
    private var rootHeight = 0

    private val hideControlsRunnable = Runnable {
        if (::player.isInitialized && player.isPlaying && !isScrubbing && gestureMode == GESTURE_NONE) {
            setControlsVisible(false)
        }
    }

    private val hideHudRunnable = Runnable { binding.hudText.visibility = View.GONE }

    private val progressUpdater = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 300)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        DisplayRefresh.lockToMaxRefreshRate(this)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.playerRoot) { _, insets ->
            applyPlayerInsets(insets)
            insets
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR

        hideSystemBars()
        showControls()
        requestNotificationPermissionIfNeeded()
        connectPlayer()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** 通过 MediaController 连接 PlaybackService 的播放器：媒体通知 / 系统媒体控件 / 厂商灵动岛胶囊都由媒体会话承载 */
    private fun connectPlayer() {
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            val controller = try {
                future.get()
            } catch (e: Exception) {
                null
            }
            if (controller == null) {
                Toast.makeText(this, R.string.player_connect_failed, Toast.LENGTH_LONG).show()
                if (!isDestroyed) finish()
                return@addListener
            }
            player = controller
            binding.playerView.player = controller
            setupListeners()
            loadPlaylist(intent)
            updatePlayPauseButton()
        }, MoreExecutors.directExecutor())
    }

    private fun setupListeners() {
        binding.btnPlayPause.setOnClickListener { togglePlayPause() }
        binding.btnPlayPauseCenter.setOnClickListener { togglePlayPause() }
        binding.btnRewind.setOnClickListener {
            player.seekBack()
            showControls()
        }
        binding.btnForward.setOnClickListener {
            player.seekForward()
            showControls()
        }
        binding.btnPrev.setOnClickListener { goPrevious() }
        binding.btnNext.setOnClickListener { goNext() }
        binding.btnBack.setOnClickListener { finish() }
        binding.btnSpeed.setOnClickListener { showSpeedMenu() }
        binding.btnResize.setOnClickListener { cycleResizeMode() }
        binding.btnRotate.setOnClickListener { toggleOrientation() }
        binding.btnEpisodes.setOnClickListener { showEpisodePicker() }
        binding.btnSubtitle.setOnClickListener { showSubtitleDialog() }

        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) binding.positionText.text = Formats.duration(progress.toLong())
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isScrubbing = true
                handler.removeCallbacks(hideControlsRunnable)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isScrubbing = false
                if (seekBar != null && ::player.isInitialized) {
                    player.seekTo(seekBar.progress.toLong())
                }
                scheduleHideControls()
            }
        })

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updatePlayPauseButton()
                if (isPlaying) {
                    scheduleHideControls()
                } else {
                    showControls()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> binding.buffering.visibility = View.VISIBLE
                    Player.STATE_READY -> {
                        binding.buffering.visibility = View.GONE
                        val duration = player.duration
                        if (duration != C.TIME_UNSET && duration > 0) {
                            binding.seekBar.max = duration.toInt()
                        }
                    }
                    Player.STATE_ENDED -> {
                        binding.buffering.visibility = View.GONE
                        savePosition(activeUri, 0L)
                    }
                    else -> binding.buffering.visibility = View.GONE
                }
                updatePlayPauseButton()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                savePosition(activeUri, lastPosition)
                activeUri = mediaItem?.localConfiguration?.uri
                lastPosition = 0L
                updateTitle()
                preloadAround(player.currentMediaItemIndex)
            }

            override fun onPlayerError(error: PlaybackException) {
                binding.buffering.visibility = View.GONE
                Toast.makeText(
                    this@PlayerActivity,
                    "无法播放该视频（${error.errorCodeName}）",
                    Toast.LENGTH_LONG
                ).show()
            }
        })
    }

    private fun loadPlaylist(intent: Intent) {
        val startUri = intent.data ?: intent.getStringExtra(EXTRA_URI)?.let { Uri.parse(it) }
        val title = intent.getStringExtra(EXTRA_TITLE)
        val external = intent.action == Intent.ACTION_VIEW
        val groupId = intent.getLongExtra(EXTRA_GROUP_ID, -1L)
        val pickedUris = intent.getStringArrayListExtra(EXTRA_URIS)
        val pickedTitles = intent.getStringArrayListExtra(EXTRA_TITLES)

        if (startUri == null && pickedUris.isNullOrEmpty() && groupId < 0) {
            finish()
            return
        }

        lifecycleScope.launch {
            val candidates: List<VideoItem> = when {
                !pickedUris.isNullOrEmpty() -> pickedUris.mapIndexed { index, uriString ->
                    val uri = Uri.parse(uriString)
                    VideoItem.external(
                        uri,
                        pickedTitles?.getOrNull(index) ?: uri.lastPathSegment ?: "视频"
                    )
                }
                groupId >= 0 -> buildGroupPlaylist(groupId)
                external -> emptyList()
                else -> emptyList()
            }

            val index = candidates.indexOfFirst { it.uri == startUri }
            if (index >= 0) {
                playlist = candidates
                startPlaylist(index)
            } else if (startUri != null) {
                playlist = listOf(
                    VideoItem.external(startUri, title ?: startUri.lastPathSegment ?: "视频")
                )
                startPlaylist(0)
            } else {
                finish()
                return@launch
            }

            val multiple = playlist.size > 1
            binding.btnPrev.visibility = if (multiple) View.VISIBLE else View.GONE
            binding.btnNext.visibility = if (multiple) View.VISIBLE else View.GONE
        }
    }

    private suspend fun buildGroupPlaylist(groupId: Long): List<VideoItem> {
        val group = GroupStore.load(this).firstOrNull { it.id == groupId } ?: return emptyList()
        val dirItems = runCatching {
            DirectoryScanner.scan(this, DirectoryStore.load(this))[groupId] ?: emptyList()
        }.getOrDefault(emptyList())
        return GroupContent.merge(dirItems, group)
    }

    private fun startPlaylist(startIndex: Int) {
        val mediaItems = playlist.mapIndexed { index, item -> buildMediaItem(item, subtitleByIndex[index]) }
        val startPosition = savedPosition(playlist[startIndex])
        player.setMediaItems(mediaItems, startIndex, startPosition)
        player.setPlaybackSpeed(playbackSpeed)
        player.prepare()
        player.playWhenReady = true
        activeUri = playlist[startIndex].uri
        lastPosition = startPosition
        preloadAround(startIndex)
        updateTitle()
        if (startPosition > 0) {
            Toast.makeText(this, R.string.resume_from_last, Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyPlayerInsets(insets: WindowInsetsCompat) {
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        binding.topBar.updatePadding(
            left = dp(6) + bars.left,
            top = dp(10) + bars.top,
            right = dp(14) + bars.right
        )
        binding.bottomBar.updatePadding(
            left = dp(12) + bars.left,
            right = dp(12) + bars.right,
            bottom = dp(8) + bars.bottom
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** 预加载当前与下一条视频整段到内存，切集/跳转时直接走内存。 */
    private fun preloadAround(index: Int) {
        VideoMemoryCache.preload(this, playlist.getOrNull(index)?.uri)
        VideoMemoryCache.preload(this, playlist.getOrNull(index + 1)?.uri)
    }

    private fun updateTitle() {
        val title = player.currentMediaItem?.mediaMetadata?.title?.toString()
            ?: playlist.getOrNull(player.currentMediaItemIndex)?.title
            ?: getString(R.string.app_name)
        binding.titleText.text = title
    }

    private fun updatePlayPauseButton() {
        val icon = if (player.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        binding.btnPlayPause.setImageResource(icon)
        binding.btnPlayPauseCenter.setImageResource(icon)
    }

    private fun togglePlayPause() {
        if (!::player.isInitialized) return
        when {
            player.playbackState == Player.STATE_ENDED -> {
                player.seekTo(0)
                player.play()
            }
            player.isPlaying -> player.pause()
            else -> player.play()
        }
        showControls()
    }

    private fun goPrevious() {
        if (player.hasPreviousMediaItem()) {
            player.seekToPreviousMediaItem()
        } else {
            Toast.makeText(this, R.string.nothing_previous, Toast.LENGTH_SHORT).show()
        }
        showControls()
    }

    private fun goNext() {
        if (player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
        } else {
            Toast.makeText(this, R.string.nothing_next, Toast.LENGTH_SHORT).show()
        }
        showControls()
    }

    /** 选集：列出当前分组（播放列表）里的全部视频，选中即跳转播放。 */
    private fun showEpisodePicker() {
        if (!::player.isInitialized || playlist.isEmpty()) return
        val labels = playlist.mapIndexed { index, item -> "${index + 1}. ${item.title}" }.toTypedArray()
        val current = player.currentMediaItemIndex.coerceIn(0, playlist.size - 1)
        AlertDialog.Builder(this)
            .setTitle(R.string.episodes)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                dialog.dismiss()
                if (which != current) {
                    player.seekTo(which, 0L)
                    player.play()
                }
                showControls()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---------- 字幕（外挂） ----------

    /** 统一构建播放条目：标题、本地封面（网络链接不挂）、可选外挂字幕。 */
    private fun buildMediaItem(item: VideoItem, subtitleUri: Uri? = null): MediaItem {
        val metadata = MediaMetadata.Builder().setTitle(item.title)
        if (item.uri.scheme != "http" && item.uri.scheme != "https") {
            metadata.setArtworkUri(ArtworkProvider.artworkUriFor(item.uri))
        }
        val builder = MediaItem.Builder()
            .setUri(item.uri)
            .setMediaMetadata(metadata.build())
        if (subtitleUri != null) {
            builder.setSubtitleConfigurations(
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(subtitleUri)
                        .setMimeType(subtitleMimeType(subtitleUri))
                        .setLanguage("zh")
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build()
                )
            )
        }
        return builder.build()
    }

    /** 按字幕文件后缀猜 MIME（ExoPlayer 支持 srt / vtt / ass-ssa / ttml）。 */
    private fun subtitleMimeType(uri: Uri): String {
        val name = uri.lastPathSegment?.lowercase().orEmpty()
        return when {
            name.endsWith(".vtt") -> "text/vtt"
            name.endsWith(".ass") || name.endsWith(".ssa") -> "text/x-ssa"
            name.endsWith(".ttml") || name.endsWith(".xml") -> "application/ttml+xml"
            else -> "application/x-subrip"
        }
    }

    /** 字幕面板（参考爱奇艺）：已有字幕时可关闭，始终可以导入本地字幕文件。 */
    private fun showSubtitleDialog() {
        if (!::player.isInitialized) return
        val hasSubtitle = player.currentMediaItem?.localConfiguration
            ?.subtitleConfigurations?.isNotEmpty() == true
        val options = if (hasSubtitle) {
            arrayOf(getString(R.string.subtitle_none), getString(R.string.subtitle_import))
        } else {
            arrayOf(getString(R.string.subtitle_import))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.subtitle)
            .setItems(options) { _, which ->
                if (hasSubtitle && which == 0) {
                    applySubtitle(null)
                } else {
                    launchSubtitlePicker()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
        showControls()
    }

    private fun launchSubtitlePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            subtitleLauncher.launch(intent)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.subtitle_import, Toast.LENGTH_SHORT).show()
        }
    }

    /** 给当前集挂上/关闭外挂字幕：按原位置重建播放列表条目（重载解码，位置与播放状态不变）。 */
    private fun applySubtitle(subtitleUri: Uri?) {
        if (!::player.isInitialized) return
        val index = player.currentMediaItemIndex
        if (index !in playlist.indices) return
        val position = player.currentPosition
        val wasPlaying = player.playWhenReady
        if (subtitleUri == null) {
            subtitleByIndex.remove(index)
        } else {
            subtitleByIndex[index] = subtitleUri
        }
        val items = playlist.mapIndexed { i, item -> buildMediaItem(item, subtitleByIndex[i]) }
        player.setMediaItems(items, index, position)
        player.prepare()
        player.playWhenReady = wasPlaying
        Toast.makeText(
            this,
            if (subtitleUri != null) R.string.subtitle_loaded else R.string.subtitle_none,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showSpeedMenu() {
        val popup = PopupMenu(this, binding.btnSpeed)
        SPEED_OPTIONS.forEachIndexed { index, speed ->
            popup.menu.add(Menu.NONE, index, index, if (speed == 1f) "1.0x（正常）" else "${speed}x")
        }
        popup.setOnMenuItemClickListener { item ->
            playbackSpeed = SPEED_OPTIONS[item.itemId]
            player.setPlaybackSpeed(playbackSpeed)
            binding.btnSpeed.text = "${playbackSpeed}x"
            true
        }
        popup.show()
        scheduleHideControls()
    }

    private fun cycleResizeMode() {
        resizeModeIndex = (resizeModeIndex + 1) % RESIZE_MODES.size
        binding.playerView.setResizeMode(RESIZE_MODES[resizeModeIndex])
        Toast.makeText(this, RESIZE_LABELS[resizeModeIndex], Toast.LENGTH_SHORT).show()
        scheduleHideControls()
    }

    private fun toggleOrientation() {
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (isLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        showControls()
    }

    private fun updateProgress() {
        if (!::player.isInitialized) return
        val duration = player.duration
        if (duration != C.TIME_UNSET && duration > 0) {
            binding.durationText.text = Formats.duration(duration)
            binding.seekBar.max = duration.toInt()
            binding.seekBar.secondaryProgress = player.bufferedPosition.coerceIn(0L, duration).toInt()
            if (!isScrubbing) {
                val position = player.currentPosition
                binding.seekBar.progress = position.coerceIn(0L, duration).toInt()
                binding.positionText.text = Formats.duration(position)
                lastPosition = position
            }
        } else {
            val fallback = playlist.getOrNull(player.currentMediaItemIndex)?.durationMs ?: 0L
            binding.durationText.text = if (fallback > 0) Formats.duration(fallback) else "--:--"
            if (!isScrubbing) {
                val position = player.currentPosition
                binding.positionText.text = Formats.duration(position)
                lastPosition = position
            }
        }
    }

    private fun showControls() {
        setControlsVisible(true)
        scheduleHideControls()
    }

    private fun scheduleHideControls() {
        handler.removeCallbacks(hideControlsRunnable)
        if (::player.isInitialized && player.isPlaying && !isScrubbing) {
            handler.postDelayed(hideControlsRunnable, CONTROLS_TIMEOUT_MS)
        }
    }

    private fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        binding.controlsRoot.animate().cancel()
        if (visible) {
            binding.controlsRoot.visibility = View.VISIBLE
            binding.controlsRoot.alpha = 1f
        } else {
            binding.controlsRoot.animate()
                .alpha(0f)
                .setDuration(180)
                .withEndAction {
                    if (!controlsVisible) binding.controlsRoot.visibility = View.GONE
                }
                .start()
        }
    }

    private fun savedPosition(item: VideoItem): Long {
        val saved = prefs.getLong(item.uri.toString(), 0L)
        if (saved < MIN_RESUME_MS) return 0L
        if (item.durationMs > 0 && item.durationMs - saved < MIN_RESUME_MS) return 0L
        return saved
    }

    private fun savePosition(uri: Uri?, position: Long) {
        if (uri == null) return
        val editor = prefs.edit()
        if (position >= MIN_RESUME_MS) {
            editor.putLong(uri.toString(), position)
        } else {
            editor.remove(uri.toString())
        }
        editor.apply()
    }

    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, binding.root)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        DisplayRefresh.lockToMaxRefreshRate(this)
        hideSystemBars()
        handler.post(progressUpdater)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(progressUpdater)
    }

    override fun onStop() {
        super.onStop()
        // 退出播放页 / 切到后台时自动暂停播放（媒体会话和通知保留，可从通知或锁屏继续播放）
        if (::player.isInitialized) {
            savePosition(activeUri, lastPosition)
            player.pause()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        if (::player.isInitialized) {
            savePosition(activeUri, lastPosition)
        }
        binding.playerView.player = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
    }

    // ---------- 手势 / 触摸 ----------

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        handleTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    private fun handleTouchEvent(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                downTime = SystemClock.elapsedRealtime()
                gestureMode = GESTURE_NONE
                touchStartedOnControls = controlsVisible && isTouchOnControls(ev.x, ev.y)
                rootWidth = binding.playerRoot.width
                rootHeight = binding.playerRoot.height
            }

            MotionEvent.ACTION_MOVE -> {
                if (touchStartedOnControls) return
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (gestureMode == GESTURE_NONE && abs(dy) > touchSlop * 2 && abs(dy) > abs(dx) * 1.2f) {
                    gestureMode = if (downX < rootWidth / 2f) GESTURE_BRIGHTNESS else GESTURE_VOLUME
                    gestureStartValue =
                        if (gestureMode == GESTURE_BRIGHTNESS) currentBrightness() else currentVolume()
                }
                if (gestureMode != GESTURE_NONE && rootHeight > 0) {
                    val fraction = -dy / (rootHeight * 0.7f)
                    val value = (gestureStartValue + fraction).coerceIn(0f, 1f)
                    if (gestureMode == GESTURE_BRIGHTNESS) {
                        setBrightness(value.coerceAtLeast(0.01f))
                        showHud("亮度 ${(value * 100).roundToInt()}%")
                    } else {
                        setVolume(value)
                        showHud("音量 ${(value * 100).roundToInt()}%")
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (gestureMode != GESTURE_NONE) {
                    gestureMode = GESTURE_NONE
                    hideHudLater()
                } else if (ev.actionMasked == MotionEvent.ACTION_UP &&
                    !touchStartedOnControls &&
                    !isTouchOnControls(ev.x, ev.y)
                ) {
                    val elapsed = SystemClock.elapsedRealtime() - downTime
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (elapsed < 350 && dx * dx + dy * dy < touchSlop * touchSlop * 4) {
                        onPlayerTap()
                    }
                }
            }
        }
    }

    /** 单击：延迟一下判定是否为双击（切换控制栏显隐）；双击：播放/暂停。 */
    private fun onPlayerTap() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTapTime <= DOUBLE_TAP_MS) {
            lastTapTime = 0L
            if (pendingSingleTap) {
                handler.removeCallbacks(singleTapRunnable)
                pendingSingleTap = false
            }
            togglePlayPause()
            return
        }
        lastTapTime = now
        pendingSingleTap = true
        handler.postDelayed(singleTapRunnable, DOUBLE_TAP_MS)
    }

    private fun isTouchOnControls(x: Float, y: Float): Boolean {
        if (!controlsVisible) return false
        return isInsideView(binding.topBar, x, y) ||
            isInsideView(binding.bottomBar, x, y) ||
            isInsideView(binding.centerBar, x, y)
    }

    private fun isInsideView(view: View, x: Float, y: Float): Boolean {
        if (view.visibility != View.VISIBLE) return false
        val location = IntArray(2)
        view.getLocationInWindow(location)
        val left = location[0].toFloat()
        val top = location[1].toFloat()
        return x >= left && x <= left + view.width && y >= top && y <= top + view.height
    }

    private fun showHud(text: String) {
        binding.hudText.text = text
        binding.hudText.visibility = View.VISIBLE
        handler.removeCallbacks(hideHudRunnable)
    }

    private fun hideHudLater() {
        handler.removeCallbacks(hideHudRunnable)
        handler.postDelayed(hideHudRunnable, 700)
    }

    private fun currentBrightness(): Float {
        val windowBrightness = window.attributes.screenBrightness
        if (windowBrightness >= 0f) return windowBrightness
        return try {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
        } catch (e: Exception) {
            0.5f
        }
    }

    private fun setBrightness(value: Float) {
        val attributes = window.attributes
        attributes.screenBrightness = value
        window.attributes = attributes
    }

    private fun currentVolume(): Float {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return 0f
        return audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()
    }

    private fun setVolume(value: Float) {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max > 0) {
            val target = (value * max).roundToInt().coerceIn(0, max)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        }
    }

    companion object {
        private const val EXTRA_URI = "extra_uri"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_GROUP_ID = "extra_group_id"
        private const val EXTRA_URIS = "extra_uris"
        private const val EXTRA_TITLES = "extra_titles"
        private const val PREFS_NAME = "playback_positions"
        private const val MIN_RESUME_MS = 5_000L
        private const val CONTROLS_TIMEOUT_MS = 3_500L
        private const val GESTURE_NONE = 0
        private const val GESTURE_BRIGHTNESS = 1
        private const val GESTURE_VOLUME = 2
        private const val DOUBLE_TAP_MS = 280L

        private val SPEED_OPTIONS = floatArrayOf(0.5f, 1f, 2f, 3f)

        private val RESIZE_MODES = intArrayOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT,
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            AspectRatioFrameLayout.RESIZE_MODE_FILL
        )
        private val RESIZE_LABELS = arrayOf("适应屏幕", "裁剪铺满", "拉伸铺满")

        fun createIntent(context: Context, uri: Uri, title: String?, groupId: Long = -1L): Intent {
            return Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_URI, uri.toString())
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_GROUP_ID, groupId)
        }

        fun createPlaylistIntent(context: Context, uris: List<String>, titles: List<String>): Intent {
            return Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_URI, uris.firstOrNull())
                .putStringArrayListExtra(EXTRA_URIS, ArrayList(uris))
                .putStringArrayListExtra(EXTRA_TITLES, ArrayList(titles))
        }
    }
}
