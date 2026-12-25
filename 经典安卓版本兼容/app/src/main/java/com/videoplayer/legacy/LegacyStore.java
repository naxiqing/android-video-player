package com.videoplayer.legacy;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;

/** 存储：分组（导入条目 + 组内隐藏）、目录绑定、播放进度；纯 SharedPreferences + JSON，API 1 可用。 */
public class LegacyStore {

    private static final String PREFS = "legacy_store";

    public static class Entry {
        public String uri;
        public String title;
        public long size;
    }

    public static class Group {
        public long id;
        public String name;
        public ArrayList<Entry> entries = new ArrayList<Entry>();
        public ArrayList<String> hidden = new ArrayList<String>();
    }

    public static class Dir {
        public String path;
        public long groupId;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, 0);
    }

    public static int sdkInt() {
        try {
            return Integer.parseInt(android.os.Build.VERSION.SDK);
        } catch (Exception e) {
            return 1;
        }
    }

    public static ArrayList<Group> loadGroups(Context c) {
        ArrayList<Group> out = new ArrayList<Group>();
        try {
            JSONArray arr = new JSONArray(prefs(c).getString("groups", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Group g = new Group();
                g.id = o.optLong("id");
                g.name = o.optString("name");
                JSONArray e = o.optJSONArray("entries");
                if (e != null) {
                    for (int j = 0; j < e.length(); j++) {
                        JSONObject eo = e.getJSONObject(j);
                        Entry en = new Entry();
                        en.uri = eo.optString("uri");
                        en.title = eo.optString("title");
                        en.size = eo.optLong("size");
                        g.entries.add(en);
                    }
                }
                JSONArray h = o.optJSONArray("hidden");
                if (h != null) {
                    for (int j = 0; j < h.length(); j++) g.hidden.add(h.optString(j));
                }
                out.add(g);
            }
        } catch (Exception ex) {
        }
        return out;
    }

    public static void saveGroups(Context c, ArrayList<Group> groups) {
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < groups.size(); i++) {
                Group g = groups.get(i);
                JSONObject o = new JSONObject();
                o.put("id", g.id);
                o.put("name", g.name);
                JSONArray e = new JSONArray();
                for (int j = 0; j < g.entries.size(); j++) {
                    Entry en = g.entries.get(j);
                    JSONObject eo = new JSONObject();
                    eo.put("uri", en.uri);
                    eo.put("title", en.title);
                    eo.put("size", en.size);
                    e.put(eo);
                }
                o.put("entries", e);
                JSONArray h = new JSONArray();
                for (int j = 0; j < g.hidden.size(); j++) h.put(g.hidden.get(j));
                o.put("hidden", h);
                arr.put(o);
            }
            prefs(c).edit().putString("groups", arr.toString()).commit();
        } catch (Exception ex) {
        }
    }

    public static ArrayList<Dir> loadDirs(Context c) {
        ArrayList<Dir> out = new ArrayList<Dir>();
        try {
            JSONArray arr = new JSONArray(prefs(c).getString("dirs", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Dir d = new Dir();
                d.path = o.optString("path");
                d.groupId = o.optLong("groupId");
                out.add(d);
            }
        } catch (Exception ex) {
        }
        return out;
    }

    public static void saveDirs(Context c, ArrayList<Dir> dirs) {
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < dirs.size(); i++) {
                Dir d = dirs.get(i);
                JSONObject o = new JSONObject();
                o.put("path", d.path);
                o.put("groupId", d.groupId);
                arr.put(o);
            }
            prefs(c).edit().putString("dirs", arr.toString()).commit();
        } catch (Exception ex) {
        }
    }

    public static long getProgress(Context c, String path) {
        return prefs(c).getLong("pos_" + path, 0L);
    }

    public static void saveProgress(Context c, String path, long pos) {
        if (pos > 3000) {
            prefs(c).edit().putLong("pos_" + path, pos).commit();
        } else {
            prefs(c).edit().remove("pos_" + path).commit();
        }
    }
}
