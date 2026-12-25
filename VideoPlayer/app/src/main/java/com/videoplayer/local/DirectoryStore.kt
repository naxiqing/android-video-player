package com.videoplayer.local

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 用户通过 SAF 授权的视频目录；每个目录绑定到一个自定义分组，扫描到的视频只在该分组显示。 */
object DirectoryStore {

    data class Directory(val uri: String, val name: String, val groupId: Long = -1L)

    private const val PREFS_NAME = "video_directories"
    private const val KEY_DIRS = "directories_json"

    fun load(context: Context): List<Directory> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DIRS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            val result = ArrayList<Directory>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                result.add(
                    Directory(
                        uri = obj.optString("uri"),
                        name = obj.optString("name"),
                        groupId = obj.optLong("groupId", -1L)
                    )
                )
            }
            result
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(context: Context, dirs: List<Directory>) {
        val array = JSONArray()
        dirs.forEach { dir ->
            array.put(
                JSONObject()
                    .put("uri", dir.uri)
                    .put("name", dir.name)
                    .put("groupId", dir.groupId)
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DIRS, array.toString())
            .apply()
    }

    fun add(context: Context, uri: String, name: String, groupId: Long): List<Directory> {
        val dirs = load(context).toMutableList()
        if (dirs.none { it.uri == uri }) {
            dirs.add(Directory(uri, name, groupId))
        }
        save(context, dirs)
        return dirs
    }

    fun remove(context: Context, uri: String): List<Directory> {
        val dirs = load(context).filterNot { it.uri == uri }
        save(context, dirs)
        return dirs
    }
}
