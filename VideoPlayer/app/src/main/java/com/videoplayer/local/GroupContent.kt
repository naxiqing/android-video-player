package com.videoplayer.local

import android.net.Uri

/**
 * 组合某个分组要显示的视频：
 * 目录扫描到的（归属该分组的目录） + 手动导入/添加的分组条目，
 * 按 uri 去重，并过滤掉在该分组「移出」过的视频。
 */
object GroupContent {

    fun merge(dirItems: List<VideoItem>, group: GroupStore.Group): List<VideoItem> {
        val hidden = group.hidden.toHashSet()
        val merged = LinkedHashMap<String, VideoItem>()
        dirItems.forEach { item ->
            val key = item.uri.toString()
            if (key !in hidden) {
                merged[key] = item
            }
        }
        group.entries.forEach { entry ->
            if (entry.uri !in hidden && entry.uri !in merged) {
                merged[entry.uri] = VideoItem.external(Uri.parse(entry.uri), entry.title)
            }
        }
        return merged.values.toList()
    }
}
