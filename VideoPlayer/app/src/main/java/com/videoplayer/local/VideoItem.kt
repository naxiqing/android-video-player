package com.videoplayer.local

import android.net.Uri
import kotlin.math.abs

data class VideoItem(
    val id: Long,
    val uri: Uri,
    val title: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int
) {
    companion object {
        /** 构造一个非媒体库来源的视频（SAF 目录中的文件、外部导入的 URI 等）。 */
        fun external(uri: Uri, title: String, sizeBytes: Long = 0L): VideoItem = VideoItem(
            id = -(abs(uri.toString().hashCode()).toLong() + 1_000_000L),
            uri = uri,
            title = title,
            durationMs = 0L,
            sizeBytes = sizeBytes,
            width = 0,
            height = 0
        )
    }
}
