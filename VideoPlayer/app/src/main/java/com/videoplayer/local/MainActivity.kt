package com.videoplayer.local

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.Interpolator
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.videoplayer.local.databinding.ActivityMainBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: VideoAdapter
    private lateinit var thumbnailLoader: ThumbnailLoader
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private var loadJob: Job? = null
    private var scannedByGroup: Map<Long, List<VideoItem>> = emptyMap()
    private var groups: List<GroupStore.Group> = emptyList()
    private var directories: List<DirectoryStore.Directory> = emptyList()
    private var currentGroupId: Long = NO_GROUP
    private var hasLoaded = false
    private var forceUiRefresh = false
    private var splashReady = false
    private var splashAnimatorRef: SplashAnimator? = null

    private val treeLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        handleTreeResult(result)
    }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        handleImportResult(result)
    }

    private val searchWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = applyFilter()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 接管系统启动画面：纯白帧（透明图标）保持到自绘启动画面就绪；之后图标从 1 像素开始「从无到有」
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition { !splashReady }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        DisplayRefresh.lockToMaxRefreshRate(this)
        DynamicColors.applyToActivityIfAvailable(this)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyWindowInsets()

        thumbnailLoader = ThumbnailLoader(this)
        adapter = VideoAdapter { position ->
            val item = adapter.itemAt(position)
            if (item != null) {
                openPlayer(item)
            }
        }
        adapter.attachThumbnailLoader(thumbnailLoader)

        binding.videoList.layoutManager = LinearLayoutManager(this)
        binding.videoList.adapter = adapter
        binding.searchInput.addTextChangedListener(searchWatcher)
        binding.btnLink.setOnClickListener { showLinkDialog() }
        binding.btnAddDir.setOnClickListener { onDirectoryButton() }
        binding.btnImport.setOnClickListener { launchImportPicker() }
        binding.btnRefresh.setOnClickListener { onRefreshClicked() }
        binding.rootSwipe.onSwipe = { toNext -> handlePageSwipe(toNext) }
        binding.rootSwipe.interceptBlocked = { x, y ->
            adapter.selectionMode ||
                isTouchInside(binding.chipsRow, x, y) ||
                isTouchInside(binding.searchBox, x, y)
        }
        setupSelectionUi()
        directories = DirectoryStore.load(this)
        migrateLegacyDirectories()
        reloadGroups()
        ensureGroupSelection()
        // 桌面长按快捷方式：跳过启动动画直接执行对应动作
        val shortcut = if (savedInstanceState == null) shortcutActionOf(intent) else null
        playSplashAnimation(savedInstanceState == null && shortcut == null)
        if (shortcut != null) {
            binding.root.post { handleShortcutAction(shortcut) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        shortcutActionOf(intent)?.let { handleShortcutAction(it) }
    }

    /** 桌面长按图标快捷方式对应的动作；非快捷方式返回 null。 */
    private fun shortcutActionOf(intent: Intent?): String? {
        return when (intent?.action) {
            ACTION_SHORTCUT_IMPORT, ACTION_SHORTCUT_ADD_DIR, ACTION_SHORTCUT_OPEN_LINK -> intent.action
            else -> null
        }
    }

    private fun handleShortcutAction(action: String) {
        when (action) {
            ACTION_SHORTCUT_IMPORT -> launchImportPicker()
            ACTION_SHORTCUT_ADD_DIR -> onDirectoryButton()
            ACTION_SHORTCUT_OPEN_LINK -> showLinkDialog()
        }
    }

    override fun onResume() {
        super.onResume()
        DisplayRefresh.lockToMaxRefreshRate(this)
        refresh()
    }

    override fun onDestroy() {
        super.onDestroy()
        splashAnimatorRef?.cancel()
        scope.cancel()
        adapter.release()
    }

    // ---------- 启动动画 ----------

    /** 启动动画入口：一镜到底交给 [SplashAnimator] 的单时间轴驱动。 */
    private fun playSplashAnimation(enabled: Boolean) {
        if (!enabled) {
            splashReady = true
            binding.splashOverlay.visibility = View.GONE
            return
        }
        binding.mainContent.alpha = 0f
        binding.headerIcon.alpha = 0f
        binding.titleText.alpha = 0f
        binding.rootSwipe.interceptBlocked = { _, _ -> true }
        val animator = SplashAnimator(
            activity = this,
            overlay = binding.splashOverlay,
            bg = binding.splashBg,
            big = binding.splashIcon,
            content = binding.mainContent,
            headerIcon = binding.headerIcon,
            titleText = binding.titleText,
            cursor = binding.titleCursor,
            onReady = { splashReady = true },
            onFinished = {
                binding.rootSwipe.interceptBlocked = { x, y ->
                    adapter.selectionMode ||
                        isTouchInside(binding.chipsRow, x, y) ||
                        isTouchInside(binding.searchBox, x, y)
                }
            }
        )
        splashAnimatorRef = animator
        animator.start()
    }

    // ---------- 分组选择 / 旧数据迁移 ----------

    /** 旧版目录没有绑定分组：自动归到第一个分组，避免目录视频无处显示。 */
    private fun migrateLegacyDirectories() {
        if (directories.isEmpty()) return
        val fallbackGroup = GroupStore.load(this).firstOrNull() ?: return
        var changed = false
        val updated = directories.map { dir ->
            if (dir.groupId <= 0L) {
                changed = true
                dir.copy(groupId = fallbackGroup.id)
            } else {
                dir
            }
        }
        if (changed) {
            directories = updated
            DirectoryStore.save(this, updated)
        }
    }

    private fun ensureGroupSelection() {
        if (groups.none { it.id == currentGroupId }) {
            currentGroupId = groups.firstOrNull()?.id ?: NO_GROUP
        }
        updateGroupChips()
    }

    // ---------- 刷新 ----------

    private fun onRefreshClicked() {
        directories = DirectoryStore.load(this)
        reloadGroups()
        ensureGroupSelection()
        // 清掉内存里的封面缓存，让列表重新加载（磁盘缓存仍保留，正常的视频瞬间出图）
        thumbnailLoader.clearMemory()
        forceUiRefresh = true
        applyFilter()
        refresh()
        Toast.makeText(this, R.string.refreshing, Toast.LENGTH_SHORT).show()
    }

    // ---------- 目录与扫描 ----------

    private fun onDirectoryButton() {
        if (directories.isEmpty()) {
            launchTreePicker()
            return
        }
        val labels = ArrayList<String>()
        directories.forEach { dir ->
            val groupName = groups.firstOrNull { it.id == dir.groupId }?.name
            labels.add(if (groupName != null) "${dir.name} · $groupName" else dir.name)
        }
        labels.add(getString(R.string.add_directory_ellipsis))
        AlertDialog.Builder(this)
            .setTitle(R.string.directory_manage)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == directories.size) {
                    launchTreePicker()
                } else {
                    confirmRemoveDirectory(directories[which])
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun launchTreePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        try {
            treeLauncher.launch(intent)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.add_directory, Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleTreeResult(result: ActivityResult) {
        if (result.resultCode != RESULT_OK) return
        val uri = result.data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
        val name = directoryName(uri)
        showDirectoryGroupDialog(uri, name)
    }

    /** 添加目录时让用户选择要把该目录放进哪个自定义分组。 */
    private fun showDirectoryGroupDialog(uri: Uri, dirName: String) {
        val labels = ArrayList<String>()
        val ids = ArrayList<Long>()
        groups.forEach {
            labels.add(it.name)
            ids.add(it.id)
        }
        labels.add(getString(R.string.new_group_ellipsis))
        ids.add(ID_NEW_GROUP)

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.pick_group_for_dir, dirName))
            .setItems(labels.toTypedArray()) { _, which ->
                val target = ids[which]
                if (target == ID_NEW_GROUP) {
                    promptGroupName(R.string.new_group, "", 0L) { name ->
                        val group = GroupStore.create(this, name, emptyList())
                        reloadGroups()
                        addDirectory(uri.toString(), dirName, group.id)
                        switchToGroup(group.id)
                    }
                } else {
                    addDirectory(uri.toString(), dirName, target)
                    switchToGroup(target)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun addDirectory(uriString: String, name: String, groupId: Long) {
        directories = DirectoryStore.add(this, uriString, name, groupId)
        Toast.makeText(this, getString(R.string.directory_added, name), Toast.LENGTH_SHORT).show()
        forceUiRefresh = true
        refresh()
    }

    private fun directoryName(treeUri: Uri): String {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: docId.substringAfter(':').substringAfterLast('/').ifEmpty { docId }
        } catch (e: Exception) {
            treeUri.lastPathSegment ?: "目录"
        }
    }

    private fun confirmRemoveDirectory(dir: DirectoryStore.Directory) {
        AlertDialog.Builder(this)
            .setTitle(R.string.remove_directory)
            .setMessage(getString(R.string.remove_directory_confirm, dir.name))
            .setPositiveButton(R.string.remove) { _, _ ->
                directories = DirectoryStore.remove(this, dir.uri)
                try {
                    contentResolver.releasePersistableUriPermission(
                        Uri.parse(dir.uri),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                }
                forceUiRefresh = true
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun refresh() {
        loadJob?.cancel()
        loadJob = scope.launch {
            val scanned = DirectoryScanner.scan(this@MainActivity, directories)
            val same = hasLoaded && scanned == scannedByGroup
            scannedByGroup = scanned
            hasLoaded = true
            if (!same || forceUiRefresh) {
                forceUiRefresh = false
                applyFilter()
            }
        }
    }

    // ---------- 列表 ----------

    private fun openPlayer(item: VideoItem) {
        val group = groups.firstOrNull { it.id == currentGroupId }
        if (group == null) return
        startActivity(PlayerActivity.createIntent(this, item.uri, item.title, group.id))
    }

    private fun baseItems(): List<VideoItem> {
        val group = groups.firstOrNull { it.id == currentGroupId } ?: return emptyList()
        val dirItems = scannedByGroup[group.id] ?: emptyList()
        return GroupContent.merge(dirItems, group)
    }

    private fun applyFilter() {
        val query = binding.searchInput.text?.toString()?.trim().orEmpty()
        val base = baseItems()
        val filtered = if (query.isEmpty()) {
            base
        } else {
            base.filter { it.title.contains(query, ignoreCase = true) }
        }
        adapter.submit(filtered)

        val group = groups.firstOrNull { it.id == currentGroupId }
        binding.summaryText.text = when {
            query.isNotEmpty() -> getString(R.string.video_count_filtered, filtered.size)
            group != null -> getString(R.string.group_summary, group.name, filtered.size)
            !hasLoaded -> getString(R.string.video_summary)
            else -> getString(R.string.no_group_summary)
        }

        val empty = hasLoaded && filtered.isEmpty()
        binding.emptyView.visibility = if (empty) View.VISIBLE else View.GONE
        binding.videoList.visibility = if (empty) View.GONE else View.VISIBLE
        binding.emptyText.setText(
            when {
                query.isNotEmpty() -> R.string.empty_search
                group == null -> R.string.empty_no_group
                else -> R.string.group_empty
            }
        )
    }

    // ---------- 分组 / 滑动切页 ----------

    /** 左右滑动屏幕：在各个分组之间循环切换页面。 */
    private fun handlePageSwipe(toNext: Boolean) {
        if (adapter.selectionMode) return
        val pages = groups.map { it.id }
        if (pages.size < 2) return
        val index = pages.indexOf(currentGroupId)
        if (index < 0) return
        val targetIndex = if (toNext) {
            (index + 1) % pages.size
        } else {
            (index - 1 + pages.size) % pages.size
        }
        switchToGroup(pages[targetIndex], if (toNext) 1 else -1)
    }

    private fun switchToGroup(groupId: Long, slideDirection: Int = 0) {
        if (adapter.selectionMode) adapter.exitSelection()
        currentGroupId = if (groups.any { it.id == groupId }) {
            groupId
        } else {
            groups.firstOrNull()?.id ?: NO_GROUP
        }
        updateGroupChips()
        applyFilter()
        binding.videoList.scrollToPosition(0)
        binding.videoList.animate().cancel()
        if (slideDirection != 0) {
            val distance = binding.videoList.width.coerceAtLeast(1) * 0.28f * slideDirection
            binding.videoList.translationX = distance
            binding.videoList.alpha = 0.35f
            binding.videoList.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(200)
                .start()
        } else {
            binding.videoList.translationX = 0f
            binding.videoList.alpha = 1f
        }
    }

    private fun reloadGroups() {
        groups = GroupStore.load(this)
        updateGroupChips()
    }

    private fun updateGroupChips() {
        val container = binding.groupChips
        container.removeAllViews()
        groups.forEach { addChip(container, it.name, it.id) }
        addChip(container, getString(R.string.new_group_chip), CHIP_CREATE)
    }

    private fun addChip(container: LinearLayout, label: String, id: Long) {
        val selected = id == currentGroupId
        val chip = TextView(this).apply {
            text = label
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(7), dp(14), dp(7))
            setTextColor(
                when {
                    selected -> MaterialColors.getColor(
                        this,
                        com.google.android.material.R.attr.colorOnSecondaryContainer,
                        Color.WHITE
                    )
                    id == CHIP_CREATE -> MaterialColors.getColor(
                        this,
                        com.google.android.material.R.attr.colorPrimary,
                        Color.BLUE
                    )
                    else -> MaterialColors.getColor(
                        this,
                        com.google.android.material.R.attr.colorOnSurface,
                        Color.BLACK
                    )
                }
            )
            setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip)
            isClickable = true
            isFocusable = true
        }
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        params.marginEnd = dp(8)
        chip.layoutParams = params
        chip.setOnClickListener {
            when (id) {
                CHIP_CREATE -> promptGroupName(R.string.new_group, "", 0L) { name ->
                    createGroup(name, emptyList())
                }
                else -> switchToGroup(id)
            }
        }
        chip.setOnLongClickListener {
            if (id == CHIP_CREATE) return@setOnLongClickListener false
            showGroupMenu(id)
            true
        }
        container.addView(chip)
    }

    private fun showGroupMenu(groupId: Long) {
        val group = groups.firstOrNull { it.id == groupId } ?: return
        val options = arrayOf(getString(R.string.rename_group), getString(R.string.delete_group))
        AlertDialog.Builder(this)
            .setTitle(group.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> promptGroupName(R.string.rename_group, group.name, group.id) { name ->
                        GroupStore.rename(this, group.id, name)
                        reloadGroups()
                        applyFilter()
                    }
                    1 -> confirmDeleteGroup(group)
                }
            }
            .show()
    }

    private fun confirmDeleteGroup(group: GroupStore.Group) {
        AlertDialog.Builder(this)
            .setTitle(R.string.delete_group)
            .setMessage(getString(R.string.delete_group_confirm, group.name))
            .setPositiveButton(R.string.delete) { _, _ ->
                GroupStore.delete(this, group.id)
                reloadGroups()
                if (groups.none { it.id == currentGroupId }) {
                    currentGroupId = groups.firstOrNull()?.id ?: NO_GROUP
                    updateGroupChips()
                }
                applyFilter()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun createGroup(name: String, entries: List<GroupStore.Entry>) {
        val group = GroupStore.create(this, name, entries)
        reloadGroups()
        switchToGroup(group.id)
        val message = if (entries.isEmpty()) {
            getString(R.string.group_created, name)
        } else {
            getString(R.string.added_to_group, name)
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun promptGroupName(titleRes: Int, initial: String, excludeId: Long, onConfirm: (String) -> Unit) {
        val editText = EditText(this).apply {
            hint = getString(R.string.group_name_hint)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
            if (initial.isNotEmpty()) {
                setText(initial)
                setSelection(initial.length)
            }
        }
        val container = FrameLayout(this)
        container.setPadding(dp(24), dp(8), dp(24), 0)
        container.addView(
            editText,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setView(container)
            .setPositiveButton(R.string.ok) { _, _ ->
                val name = editText.text?.toString()?.trim().orEmpty()
                when {
                    name.isEmpty() ->
                        Toast.makeText(this, R.string.group_name_empty, Toast.LENGTH_SHORT).show()
                    groups.any { it.id != excludeId && it.name.equals(name, ignoreCase = true) } ->
                        Toast.makeText(this, R.string.group_exists, Toast.LENGTH_SHORT).show()
                    else -> onConfirm(name)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---------- 多选 ----------

    private fun setupSelectionUi() {
        adapter.onSelectionChanged = { active, count ->
            binding.headerRow.visibility = if (active) View.GONE else View.VISIBLE
            binding.selectionBar.visibility = if (active) View.VISIBLE else View.GONE
            binding.chipsRow.visibility = if (active) View.GONE else View.VISIBLE
            binding.searchBox.visibility = if (active) View.GONE else View.VISIBLE
            binding.selectionCount.text = getString(R.string.selection_count, count)
        }
        binding.btnSelectionClose.setOnClickListener { adapter.exitSelection() }
        binding.btnSelectionMore.setOnClickListener { showSelectionMenu() }
        binding.btnAddToGroup.setOnClickListener { showAddSelectionToGroupDialog() }
    }

    private fun showSelectionMenu() {
        val selected = adapter.selectedItems()
        val popup = PopupMenu(this, binding.btnSelectionMore)
        popup.menu.add(0, MENU_SELECT_ALL, 0, getString(R.string.select_all))
        var order = 1
        if (selected.size == 1) {
            popup.menu.add(0, MENU_PROPERTIES, order++, getString(R.string.video_properties))
        }
        if (groups.any { it.id == currentGroupId }) {
            popup.menu.add(0, MENU_REMOVE_FROM_GROUP, order++, getString(R.string.remove_from_group))
        }
        popup.menu.add(0, MENU_CANCEL, order, getString(R.string.cancel_selection))
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_SELECT_ALL -> adapter.selectAll()
                MENU_PROPERTIES -> selected.firstOrNull()?.let { showPropertiesDialog(it) }
                MENU_REMOVE_FROM_GROUP -> removeSelectionFromCurrentGroup()
                MENU_CANCEL -> adapter.exitSelection()
            }
            true
        }
        popup.show()
    }

    /** 显示视频属性：名称、时长、分辨率、大小、类型、位置、上次播放进度。 */
    private fun showPropertiesDialog(item: VideoItem) {
        val info = thumbnailLoader.peek(item.id)
        val durationMs = if (info != null && info.durationMs > 0) info.durationMs else item.durationMs
        val width = if (info != null && info.width > 0) info.width else item.width
        val height = if (info != null && info.height > 0) info.height else item.height
        var sizeBytes = item.sizeBytes
        if (sizeBytes <= 0L) {
            sizeBytes = try {
                contentResolver.query(
                    item.uri,
                    arrayOf(MediaStore.MediaColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                        if (index >= 0 && !cursor.isNull(index)) cursor.getLong(index) else 0L
                    } else {
                        0L
                    }
                } ?: 0L
            } catch (e: Exception) {
                0L
            }
        }
        val mime = try {
            contentResolver.getType(item.uri)
        } catch (e: Exception) {
            null
        }
        val location = try {
            if (DocumentsContract.isDocumentUri(this, item.uri)) {
                val docId = DocumentsContract.getDocumentId(item.uri)
                val striped = if (docId.startsWith("primary:")) "内部存储/" + docId.removePrefix("primary:") else docId
                striped.replace(':', '/')
            } else {
                item.uri.toString()
            }
        } catch (e: Exception) {
            item.uri.toString()
        }
        val progress = getSharedPreferences("playback_positions", MODE_PRIVATE)
            .getLong(item.uri.toString(), 0L)

        val lines = ArrayList<String>()
        lines.add(getString(R.string.prop_duration, if (durationMs > 0) Formats.duration(durationMs) else getString(R.string.prop_unknown)))
        lines.add(
            getString(
                R.string.prop_resolution,
                if (width > 0 && height > 0) "${width}×${height}" else getString(R.string.prop_unknown)
            )
        )
        lines.add(getString(R.string.prop_size, if (sizeBytes > 0) Formats.size(sizeBytes) else getString(R.string.prop_unknown)))
        lines.add(getString(R.string.prop_type, mime ?: getString(R.string.prop_unknown)))
        lines.add(getString(R.string.prop_path, location))
        if (progress > 0) {
            lines.add(getString(R.string.prop_progress, Formats.duration(progress)))
        }
        val message = lines.joinToString("\n")

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.properties_title)
            .setMessage(message)
            .setPositiveButton(R.string.ok, null)
            .setNeutralButton(R.string.copy, null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText(item.title, message))
            Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showAddSelectionToGroupDialog() {
        val selected = adapter.selectedItems()
        if (selected.isEmpty()) return
        val entries = selected.map { GroupStore.Entry(it.uri.toString(), it.title) }

        val labels = ArrayList<String>()
        val ids = ArrayList<Long>()
        groups.forEach {
            labels.add(it.name)
            ids.add(it.id)
        }
        labels.add(getString(R.string.new_group_ellipsis))
        ids.add(ID_NEW_GROUP)

        AlertDialog.Builder(this)
            .setTitle(R.string.add_to_group)
            .setItems(labels.toTypedArray()) { _, which ->
                val target = ids[which]
                if (target == ID_NEW_GROUP) {
                    promptGroupName(R.string.new_group, "", 0L) { name ->
                        val group = GroupStore.create(this, name, entries)
                        reloadGroups()
                        adapter.exitSelection()
                        switchToGroup(group.id)
                        Toast.makeText(this, getString(R.string.added_to_group, group.name), Toast.LENGTH_SHORT).show()
                    }
                } else {
                    val groupName = groups.firstOrNull { it.id == target }?.name.orEmpty()
                    val added = GroupStore.addEntries(this, target, entries)
                    reloadGroups()
                    adapter.exitSelection()
                    applyFilter()
                    val message = if (added > 0) {
                        getString(R.string.added_to_group, groupName)
                    } else {
                        getString(R.string.already_in_group, groupName)
                    }
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 只从当前分组移除：手动添加的删条目，目录扫描来的记到该分组的移出列表；其他分组不受影响。 */
    private fun removeSelectionFromCurrentGroup() {
        val group = groups.firstOrNull { it.id == currentGroupId } ?: return
        val selected = adapter.selectedItems()
        if (selected.isEmpty()) return
        val count = selected.size
        val uris = selected.map { it.uri.toString() }
        GroupStore.removeEntries(this, group.id, uris)
        GroupStore.hideInGroup(this, group.id, uris)
        adapter.exitSelection()
        reloadGroups()
        applyFilter()
        Toast.makeText(this, getString(R.string.removed_from_group, count), Toast.LENGTH_SHORT).show()
    }

    // ---------- 导入 ----------

    private fun launchImportPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            importLauncher.launch(intent)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.import_video, Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleImportResult(result: ActivityResult) {
        if (result.resultCode != RESULT_OK) return
        val data = result.data ?: return
        val uris = ArrayList<Uri>()
        val clip = data.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { uris.add(it) }
            }
        } else {
            data.data?.let { uris.add(it) }
        }
        if (uris.isEmpty()) return

        uris.forEach { uri ->
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
        }
        val entries = uris.map { uri -> GroupStore.Entry(uri.toString(), displayTitle(uri)) }
        showImportTargetDialog(entries)
    }

    private fun displayTitle(uri: Uri): String {
        val name = try {
            contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (e: Exception) {
            null
        } ?: uri.lastPathSegment ?: "视频"
        return name.substringBeforeLast('.', name).ifBlank { name }
    }

    /** 导入时让用户选择自定义分组（已有分组或新建分组）。 */
    private fun showImportTargetDialog(entries: List<GroupStore.Entry>) {
        val labels = ArrayList<String>()
        val ids = ArrayList<Long>()
        groups.forEach {
            labels.add(it.name)
            ids.add(it.id)
        }
        labels.add(getString(R.string.new_group_ellipsis))
        ids.add(ID_NEW_GROUP)

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.import_target_title, entries.size))
            .setItems(labels.toTypedArray()) { _, which ->
                val target = ids[which]
                if (target == ID_NEW_GROUP) {
                    promptGroupName(R.string.new_group, "", 0L) { name ->
                        createGroup(name, entries)
                    }
                } else {
                    val groupName = groups.firstOrNull { it.id == target }?.name.orEmpty()
                    val added = GroupStore.addEntries(this, target, entries)
                    reloadGroups()
                    switchToGroup(target)
                    val message = if (added > 0) {
                        getString(R.string.added_to_group, groupName)
                    } else {
                        getString(R.string.already_in_group, groupName)
                    }
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---------- 外链 ----------

    private fun showLinkDialog() {
        val editText = EditText(this).apply {
            hint = getString(R.string.link_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = try {
            clipboard?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
        } catch (e: Exception) {
            null
        }
        if (!clip.isNullOrEmpty() && (clip.startsWith("http://") || clip.startsWith("https://"))) {
            editText.setText(clip)
            editText.setSelection(clip.length)
        }

        val container = FrameLayout(this)
        container.setPadding(dp(24), dp(8), dp(24), 0)
        container.addView(
            editText,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.open_link)
            .setView(container)
            .setPositiveButton(R.string.open) { _, _ ->
                val text = editText.text?.toString()?.trim().orEmpty()
                if (text.isEmpty()) {
                    Toast.makeText(this, R.string.link_empty, Toast.LENGTH_SHORT).show()
                } else {
                    startActivity(WebActivity.createIntent(this, text))
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun isTouchInside(target: View, x: Float, y: Float): Boolean {
        if (target.visibility != View.VISIBLE) return false
        val root = binding.rootSwipe
        val targetLocation = IntArray(2)
        target.getLocationInWindow(targetLocation)
        val rootLocation = IntArray(2)
        root.getLocationInWindow(rootLocation)
        val left = (targetLocation[0] - rootLocation[0]).toFloat()
        val top = (targetLocation[1] - rootLocation[1]).toFloat()
        return x >= left && x <= left + target.width && y >= top && y <= top + target.height
    }

    private fun applyWindowInsets() {
        // 给主内容留出系统栏/刘海/输入法空间；根容器不设内边距，让白色启动画面能铺满整屏（含状态栏、导航栏后面）
        ViewCompat.setOnApplyWindowInsetsListener(binding.mainContent) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            insets
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val NO_GROUP = -100L
        private const val CHIP_CREATE = -1L
        private const val ID_NEW_GROUP = -3L
        private const val SPLASH_MARGIN_DP = 24

        private const val MENU_SELECT_ALL = 0
        private const val MENU_REMOVE_FROM_GROUP = 1
        private const val MENU_CANCEL = 2
        private const val MENU_PROPERTIES = 3

        private const val ACTION_SHORTCUT_IMPORT = "com.videoplayer.local.action.IMPORT_VIDEO"
        private const val ACTION_SHORTCUT_ADD_DIR = "com.videoplayer.local.action.ADD_DIRECTORY"
        private const val ACTION_SHORTCUT_OPEN_LINK = "com.videoplayer.local.action.OPEN_LINK"
    }
}
