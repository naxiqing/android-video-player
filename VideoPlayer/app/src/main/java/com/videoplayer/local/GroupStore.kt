package com.videoplayer.local

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object GroupStore {

    data class Entry(val uri: String, val title: String)

    data class Group(
        val id: Long,
        val name: String,
        val entries: List<Entry>,
        /** 该分组里「移出」过的视频（只在这个分组隐藏，目录扫描到的视频靠它隐藏）。 */
        val hidden: List<String> = emptyList()
    )

    private const val PREFS_NAME = "video_groups"
    private const val KEY_GROUPS = "groups_json"

    fun load(context: Context): List<Group> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_GROUPS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            val result = ArrayList<Group>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val entriesArray = obj.optJSONArray("entries") ?: JSONArray()
                val entries = ArrayList<Entry>(entriesArray.length())
                for (j in 0 until entriesArray.length()) {
                    val entry = entriesArray.getJSONObject(j)
                    entries.add(Entry(entry.optString("uri"), entry.optString("title")))
                }
                val hiddenArray = obj.optJSONArray("hidden") ?: JSONArray()
                val hidden = ArrayList<String>(hiddenArray.length())
                for (j in 0 until hiddenArray.length()) {
                    hidden.add(hiddenArray.optString(j))
                }
                result.add(Group(obj.optLong("id"), obj.optString("name"), entries, hidden))
            }
            result
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(context: Context, groups: List<Group>) {
        val array = JSONArray()
        groups.forEach { group ->
            val obj = JSONObject()
            obj.put("id", group.id)
            obj.put("name", group.name)
            val entriesArray = JSONArray()
            group.entries.forEach { entry ->
                entriesArray.put(JSONObject().put("uri", entry.uri).put("title", entry.title))
            }
            obj.put("entries", entriesArray)
            val hiddenArray = JSONArray()
            group.hidden.forEach { hiddenArray.put(it) }
            obj.put("hidden", hiddenArray)
            array.put(obj)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GROUPS, array.toString())
            .apply()
    }

    fun create(context: Context, name: String, entries: List<Entry>): Group {
        val groups = load(context).toMutableList()
        val group = Group(System.currentTimeMillis(), name, entries)
        groups.add(group)
        save(context, groups)
        return group
    }

    fun rename(context: Context, id: Long, newName: String) {
        val groups = load(context).toMutableList()
        val index = groups.indexOfFirst { it.id == id }
        if (index < 0) return
        groups[index] = groups[index].copy(name = newName)
        save(context, groups)
    }

    fun delete(context: Context, id: Long) {
        val groups = load(context).toMutableList()
        if (groups.removeAll { it.id == id }) {
            save(context, groups)
        }
    }

    /** 返回真正新增的条目数量；重新加入的 uri 会从该分组的移出列表里恢复。 */
    fun addEntries(context: Context, id: Long, entries: List<Entry>): Int {
        val groups = load(context).toMutableList()
        val index = groups.indexOfFirst { it.id == id }
        if (index < 0) return 0
        val group = groups[index]
        val existing = group.entries.mapTo(HashSet()) { it.uri }
        val merged = group.entries.toMutableList()
        var added = 0
        val incoming = entries.mapTo(HashSet()) { it.uri }
        entries.forEach { entry ->
            if (existing.add(entry.uri)) {
                merged.add(entry)
                added++
            }
        }
        val remainingHidden = group.hidden.filterNot { it in incoming }
        if (added > 0 || remainingHidden.size != group.hidden.size) {
            groups[index] = group.copy(entries = merged, hidden = remainingHidden)
            save(context, groups)
        }
        return added
    }

    fun removeEntries(context: Context, id: Long, uris: Collection<String>) {
        val groups = load(context).toMutableList()
        val index = groups.indexOfFirst { it.id == id }
        if (index < 0) return
        val group = groups[index]
        val removeSet = uris.toHashSet()
        val remaining = group.entries.filter { it.uri !in removeSet }
        if (remaining.size != group.entries.size) {
            groups[index] = group.copy(entries = remaining)
            save(context, groups)
        }
    }

    /** 把 uri 加入该分组的「移出」列表：只在这个分组隐藏（目录扫描到的视频靠它移出）。 */
    fun hideInGroup(context: Context, id: Long, uris: Collection<String>) {
        val groups = load(context).toMutableList()
        val index = groups.indexOfFirst { it.id == id }
        if (index < 0) return
        val group = groups[index]
        val hidden = group.hidden.toMutableSet()
        var changed = false
        uris.forEach { if (hidden.add(it)) changed = true }
        if (changed) {
            groups[index] = group.copy(hidden = hidden.toList())
            save(context, groups)
        }
    }
}
