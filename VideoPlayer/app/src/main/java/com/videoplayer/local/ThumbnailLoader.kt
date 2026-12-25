package com.videoplayer.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * 封面/元数据加载器：
 * - 内存 LruCache + 磁盘缓存（cacheDir/thumbs/<md5>.jpg + .meta）
 * - 普通视频：MediaMetadataRetriever 一次拿到封面 + 时长/分辨率
 * - .ts/.m2ts：TS 没有索引，MMR 打开就要扫全文件（约 2 秒）；改为「两段式」：
 *   先只拷贝文件开头一小段到临时文件，从里面截出封面（几百毫秒内出图）并立即返回；
 *   时长/分辨率由后台任务用完整文件补全，完成后通过 [onInfoUpdated] 通知界面刷新
 * - 信号量限制并发截帧；同一视频用分段锁保证只截一次
 * - 提取失败的条目不会写缓存（避免把空结果永久缓存）
 */
class ThumbnailLoader(private val context: Context) {

    data class MediaInfo(
        val thumbnail: Bitmap?,
        val durationMs: Long,
        val width: Int,
        val height: Int
    )

    /** 后台补全时长/分辨率后回调（id 为 VideoItem.id）。 */
    var onInfoUpdated: ((Long) -> Unit)? = null

    private val memory = object : LruCache<Long, MediaInfo>(
        (Runtime.getRuntime().maxMemory() / 1024 / 12).toInt()
    ) {
        override fun sizeOf(key: Long, value: MediaInfo): Int =
            ((value.thumbnail?.byteCount ?: 0) / 1024) + 1
    }

    private val cacheDir = File(context.cacheDir, "thumbs")

    /** 真正做截帧/解码/拷贝的并发上限。 */
    private val limiter = Semaphore(6)

    /** 同一个条目同一时间只允许一个协程在提取。 */
    private val locks = Array(16) { Mutex() }

    private val loaderScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fullMetaQueue: MutableSet<Long> = java.util.Collections.synchronizedSet(HashSet())

    fun peek(id: Long): MediaInfo? = memory.get(id)

    /** 手动刷新时清空内存缓存：封面会重新从磁盘/视频加载。 */
    fun clearMemory() {
        memory.evictAll()
    }

    suspend fun load(item: VideoItem): MediaInfo = withContext(Dispatchers.IO) {
        memory.get(item.id)?.let {
            ensureFullMeta(item, it)
            return@withContext it
        }
        loadFromDisk(item)?.let {
            memory.put(item.id, it)
            ensureFullMeta(item, it)
            return@withContext it
        }
        val lock = locks[((item.id.hashCode() and 0x7fffffff) % locks.size)]
        lock.withLock {
            memory.get(item.id)?.let {
                ensureFullMeta(item, it)
                return@withLock it
            }
            loadFromDisk(item)?.let {
                memory.put(item.id, it)
                ensureFullMeta(item, it)
                return@withLock it
            }
            val info = limiter.withPermit {
                currentCoroutineContext().ensureActive()
                extractFast(item)
            }
            // 提取失败（既没封面也没元数据）时不缓存，下次绑定/刷新会重试
            if (info.thumbnail != null || info.durationMs > 0L) {
                memory.put(item.id, info)
                saveToDisk(item, info)
            }
            ensureFullMeta(item, info)
            info
        }
    }

    /** 快速路径：TS/大 TS 变体先截前缀取封面，其他类型直接完整提取。 */
    private fun extractFast(item: VideoItem): MediaInfo {
        if (isTs(item)) {
            extractThumbFromPrefix(item)?.let { return it }
        }
        return extract(item)
    }

    private fun isTs(item: VideoItem): Boolean {
        val s = item.uri.toString().lowercase()
        return s.endsWith(".ts") || s.endsWith(".m2ts")
    }

    /** 只读文件开头一小段（约 34 秒内容）到临时文件，从里面截一帧当封面，速度快很多。 */
    private fun extractThumbFromPrefix(item: VideoItem): MediaInfo? {
        val part = File(cacheDir, hashName(item) + ".part")
        return try {
            if (!cacheDir.exists()) cacheDir.mkdirs()
            val input = context.contentResolver.openInputStream(item.uri) ?: return null
            input.use { ins ->
                FileOutputStream(part).use { out ->
                    val buffer = ByteArray(256 * 1024)
                    var total = 0L
                    while (total < PREFIX_BYTES) {
                        val read = ins.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        total += read
                    }
                }
            }
            if (!part.exists() || part.length() < 188L * 3) return null
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(part.absolutePath)
                var frame: Bitmap? = null
                val times = longArrayOf(2_000_000L, 0L, -1L)
                for (t in times) {
                    frame = if (Build.VERSION.SDK_INT >= 27) {
                        retriever.getScaledFrameAtTime(
                            t,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            TARGET_WIDTH,
                            TARGET_HEIGHT
                        )
                    } else {
                        retriever
                            .getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?.let { scaleDown(it) }
                    }
                    if (frame != null) break
                }
                val width = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 0
                val height = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 0
                if (frame != null) MediaInfo(frame, 0L, width, height) else null
            } finally {
                try {
                    retriever.release()
                } catch (_: Throwable) {
                }
            }
        } catch (t: Throwable) {
            null
        } finally {
            try {
                part.delete()
            } catch (_: Throwable) {
            }
        }
    }

    /** 如果还缺时长（TS 快速路径返回的结果），后台用完整文件补上，完成后通知界面刷新。 */
    private fun ensureFullMeta(item: VideoItem, info: MediaInfo) {
        if (info.durationMs > 0L) return
        if (!fullMetaQueue.add(item.id)) return
        loaderScope.launch {
            try {
                val meta = limiter.withPermit {
                    currentCoroutineContext().ensureActive()
                    fullMeta(item)
                }
                if (meta.durationMs > 0L) {
                    val current = memory.get(item.id)
                    val merged = MediaInfo(
                        thumbnail = current?.thumbnail ?: info.thumbnail,
                        durationMs = meta.durationMs,
                        width = if (meta.width > 0) meta.width else info.width,
                        height = if (meta.height > 0) meta.height else info.height
                    )
                    memory.put(item.id, merged)
                    saveToDisk(item, merged)
                    withContext(Dispatchers.Main) {
                        onInfoUpdated?.invoke(item.id)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                fullMetaQueue.remove(item.id)
            }
        }
    }

    private fun fullMeta(item: VideoItem): MediaInfo {
        var durationMs = 0L
        var width = 0
        var height = 0
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, item.uri)
            durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            width = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            height = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
        } catch (t: Throwable) {
            // 读取失败保持 0
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {
            }
        }
        return MediaInfo(null, durationMs, width, height)
    }

    private fun extract(item: VideoItem): MediaInfo {
        var thumbnail: Bitmap? = null
        var durationMs = item.durationMs
        var width = item.width
        var height = item.height

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            item.uri.authority == MediaStore.AUTHORITY
        ) {
            thumbnail = try {
                context.contentResolver
                    .loadThumbnail(item.uri, Size(TARGET_WIDTH, TARGET_HEIGHT), CancellationSignal())
                    ?.let { scaleDown(it) }
            } catch (t: Throwable) {
                null
            }
        }

        if (thumbnail == null || durationMs <= 0L || width <= 0 || height <= 0) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, item.uri)
                if (thumbnail == null) {
                    thumbnail = if (Build.VERSION.SDK_INT >= 27) {
                        retriever.getScaledFrameAtTime(
                            -1,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            TARGET_WIDTH,
                            TARGET_HEIGHT
                        )
                    } else {
                        retriever
                            .getFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?.let { scaleDown(it) }
                    }
                }
                if (durationMs <= 0L) {
                    durationMs = retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                }
                if (width <= 0 || height <= 0) {
                    val w = retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        ?.toIntOrNull() ?: 0
                    val h = retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        ?.toIntOrNull() ?: 0
                    if (w > 0) width = w
                    if (h > 0) height = h
                }
            } catch (t: Throwable) {
                // 无法读取元数据时保持已有值
            } finally {
                try {
                    retriever.release()
                } catch (_: Throwable) {
                }
            }
        }
        return MediaInfo(thumbnail, durationMs, width, height)
    }

    private fun scaleDown(source: Bitmap): Bitmap {
        if (source.width <= TARGET_WIDTH) return source
        val height = (source.height * (TARGET_WIDTH.toFloat() / source.width))
            .toInt()
            .coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(source, TARGET_WIDTH, height, true)
        if (scaled !== source) source.recycle()
        return scaled
    }

    private fun loadFromDisk(item: VideoItem): MediaInfo? {
        val metaFile = metaFile(item)
        if (!metaFile.exists()) return null
        var durationMs = 0L
        var width = 0
        var height = 0
        try {
            val parts = metaFile.readText().split(',')
            durationMs = parts.getOrNull(0)?.toLongOrNull() ?: 0L
            width = parts.getOrNull(1)?.toIntOrNull() ?: 0
            height = parts.getOrNull(2)?.toIntOrNull() ?: 0
        } catch (t: Throwable) {
            return null
        }
        var bitmap: Bitmap? = null
        try {
            val thumbFile = thumbFile(item)
            if (thumbFile.exists()) {
                bitmap = BitmapFactory.decodeFile(thumbFile.absolutePath)
            }
        } catch (_: Throwable) {
        }
        // 既没有封面也没有任何元数据 → 说明是上次提取失败留下的无效缓存，重新提取
        if (bitmap == null && durationMs <= 0L) return null
        return MediaInfo(bitmap, durationMs, width, height)
    }

    private fun saveToDisk(item: VideoItem, info: MediaInfo) {
        // 提取完全失败时不写缓存，避免把空结果永久缓存下来
        if (info.thumbnail == null && info.durationMs <= 0L) return
        try {
            if (!cacheDir.exists()) cacheDir.mkdirs()
            info.thumbnail?.let { bitmap ->
                val file = thumbFile(item)
                val temp = File(cacheDir, file.name + ".tmp")
                FileOutputStream(temp).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
                }
                if (!temp.renameTo(file)) {
                    temp.copyTo(file, overwrite = true)
                    temp.delete()
                }
            }
            metaFile(item).writeText("${info.durationMs},${info.width},${info.height}")
        } catch (_: Throwable) {
        }
    }

    private fun thumbFile(item: VideoItem): File = File(cacheDir, hashName(item) + ".jpg")

    private fun metaFile(item: VideoItem): File = File(cacheDir, hashName(item) + ".meta")

    private fun hashName(item: VideoItem): String {
        val digest = MessageDigest.getInstance("MD5").digest(item.uri.toString().toByteArray())
        val builder = StringBuilder(digest.size * 2)
        digest.forEach { b -> builder.append("%02x".format(b)) }
        return builder.toString()
    }

    companion object {
        const val TARGET_WIDTH = 360
        const val TARGET_HEIGHT = 360
        private const val PREFIX_BYTES = 4L * 1024 * 1024
    }
}
