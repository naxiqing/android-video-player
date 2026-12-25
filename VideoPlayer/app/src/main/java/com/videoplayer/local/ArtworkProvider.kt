package com.videoplayer.local

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * 为媒体会话 / 媒体通知（含各厂商「灵动岛」胶囊）提供视频封面图标。
 *
 * artworkUri 形如：content://com.videoplayer.local.artwork/art?v=<encoded video uri>
 * 首次请求时用 MediaMetadataRetriever 截取一帧，缩放到 512px 内并转成 JPEG 缓存到 cacheDir。
 */
class ArtworkProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String = "image/jpeg"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val videoUriString = uri.getQueryParameter(QUERY_VIDEO)
            ?: throw FileNotFoundException("missing video uri")
        val context = context ?: throw FileNotFoundException("no context")
        val dir = File(context.cacheDir, "artwork")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, fileNameFor(videoUriString))
        if (!file.exists() || file.length() == 0L) {
            // 列表已经截过帧的话直接复用（同一份视频不再重复解码）
            val listThumb = File(File(context.cacheDir, "thumbs"), fileNameFor(videoUriString))
            if (listThumb.exists() && listThumb.length() > 0L) {
                listThumb.copyTo(file, overwrite = true)
                return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            val temp = File(dir, file.name + ".tmp")
            try {
                val bitmap = extractFrame(context, Uri.parse(videoUriString))
                    ?: throw FileNotFoundException("no video frame")
                FileOutputStream(temp).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
                }
                bitmap.recycle()
                if (!temp.renameTo(file)) {
                    temp.copyTo(file, overwrite = true)
                    temp.delete()
                }
            } catch (e: Exception) {
                temp.delete()
                throw FileNotFoundException(e.message)
            }
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun extractFrame(context: Context, videoUri: Uri): Bitmap? {
        return try {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, videoUri)
                val frame = if (Build.VERSION.SDK_INT >= 27) {
                    retriever.getScaledFrameAtTime(
                        -1,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        MAX_SIDE,
                        MAX_SIDE
                    )
                } else {
                    retriever.getFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
                frame?.let { scaleForArtwork(it) }
            } finally {
                try {
                    retriever.release()
                } catch (_: Exception) {
                }
            }
        } catch (t: Throwable) {
            null
        }
    }

    private fun scaleForArtwork(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        if (width <= MAX_SIDE && height <= MAX_SIDE) return source
        val scale = MAX_SIDE.toFloat() / maxOf(width, height)
        val newWidth = (width * scale).toInt().coerceAtLeast(1)
        val newHeight = (height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(source, newWidth, newHeight, true)
        if (scaled !== source) source.recycle()
        return scaled
    }

    private fun fileNameFor(key: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(key.toByteArray())
        val name = StringBuilder(digest.size * 2)
        digest.forEach { b -> name.append("%02x".format(b)) }
        return "$name.jpg"
    }

    companion object {
        const val AUTHORITY = "com.videoplayer.local.artwork"
        private const val QUERY_VIDEO = "v"
        private const val MAX_SIDE = 512

        fun artworkUriFor(videoUri: Uri): Uri =
            Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath("art")
                .appendQueryParameter(QUERY_VIDEO, videoUri.toString())
                .build()
    }
}
