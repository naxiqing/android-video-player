package com.videoplayer.legacy;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.os.Handler;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;

/**
 * 经典安卓版本兼容 主界面（仅 API 1 起就有的控件/接口）：
 * 可见按钮：新建分组 / 添加目录（绑定到当前分组） / 导入视频（API19+ SAF） / 刷新 / 更多；
 * 同时保留 OptionsMenu 兼容带菜单键的老机器。
 */
public class LegacyMainActivity extends Activity {

    private static final String[] VIDEO_EXT = {
            ".mp4", ".3gp", ".3g2", ".mkv", ".avi", ".mov", ".flv", ".ts",
            ".wmv", ".webm", ".m4v", ".mpg", ".mpeg", ".rmvb", ".rm"
    };
    private static final int REQ_IMPORT = 1001;

    /** 列表项：目录扫描出来的文件（path key, isUri=false）或导入的 content uri（isUri=true）。 */
    private static class Item {
        String key;
        String title;
        long size;
        boolean isUri;
    }

    private EditText searchInput;
    private Spinner groupSpinner;
    private TextView summary;
    private ListView listView;
    private Button btnImport;
    private final ArrayList<LegacyStore.Group> groups = new ArrayList<LegacyStore.Group>();
    private final ArrayList<LegacyStore.Dir> dirs = new ArrayList<LegacyStore.Dir>();
    private final HashMap<Long, ArrayList<Item>> scanned = new HashMap<Long, ArrayList<Item>>();
    private final ArrayList<Item> listData = new ArrayList<Item>();
    private final HashSet<String> selected = new HashSet<String>();
    private int currentGroupIndex = -1;
    private boolean selectionMode = false;
    private boolean spinnerReady = false;
    private final HashMap<String, LegacyThumbs.Info> infoCache = new HashMap<String, LegacyThumbs.Info>();
    private final HashSet<String> infoLoading = new HashSet<String>();
    private final Handler uiHandler = new Handler();
    private final ExecutorService thumbPool = Executors.newFixedThreadPool(2);

    private final BaseAdapter adapter = new BaseAdapter() {
        public int getCount() { return listData.size(); }
        public Object getItem(int position) { return listData.get(position); }
        public long getItemId(int position) { return position; }
        public View getView(int position, View convertView, ViewGroup parent) {
            Item it = listData.get(position);
            LinearLayout row = new LinearLayout(LegacyMainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(6), dp(8), dp(6));

            ImageView iv = new ImageView(LegacyMainActivity.this);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(96), dp(54));
            iv.setLayoutParams(ilp);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackgroundColor(0xFF333333);
            LegacyThumbs.Info info = infoCache.get(it.key);
            if (info != null && info.thumb != null) iv.setImageBitmap(info.thumb);
            row.addView(iv);

            LinearLayout col = new LinearLayout(LegacyMainActivity.this);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.weight = 1f;
            clp.leftMargin = dp(10);
            col.setLayoutParams(clp);

            TextView title = new TextView(LegacyMainActivity.this);
            String prefix = selectionMode ? (selected.contains(it.key) ? "[✓] " : "[   ] ") : "";
            title.setText(prefix + it.title);
            title.setTextSize(15);
            title.setTextColor(0xFFFFFFFF);
            title.setSingleLine(true);
            col.addView(title);

            TextView sub = new TextView(LegacyMainActivity.this);
            StringBuilder sb = new StringBuilder();
            if (info != null && info.durationMs > 0) sb.append(durationOf(info.durationMs));
            if (it.size > 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(sizeOf(it.size));
            }
            sub.setText(sb.toString());
            sub.setTextSize(12);
            sub.setTextColor(0xFFAAAAAA);
            col.addView(sub);

            row.addView(col);
            if (LegacyStore.sdkInt() >= 10) requestInfo(it);
            return row;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        findViewById(R.id.mainLayout).requestFocus();
        searchInput = (EditText) findViewById(R.id.searchInput);
        groupSpinner = (Spinner) findViewById(R.id.groupSpinner);
        summary = (TextView) findViewById(R.id.summary);
        listView = (ListView) findViewById(R.id.listView);
        btnImport = (Button) findViewById(R.id.btnImport);
        listView.setAdapter(adapter);

        findViewById(R.id.btnNewGroup).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { promptGroupName("新建分组", "", -1); }
        });
        findViewById(R.id.btnAddDir).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { promptAddDir(); }
        });
        btnImport.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { startImport(); }
        });
        findViewById(R.id.btnRefresh).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                scanAll();
                applyFilter();
                Toast.makeText(LegacyMainActivity.this, "已刷新", Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.btnMore).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showMoreDialog(); }
        });
        if (LegacyStore.sdkInt() < 19) btnImport.setVisibility(View.GONE);

        searchInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) { applyFilter(); }
        });
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= listData.size()) return;
                Item it = listData.get(position);
                if (selectionMode) {
                    if (!selected.remove(it.key)) selected.add(it.key);
                    if (selected.size() == 0) exitSelection();
                    else updateSummary();
                    adapter.notifyDataSetChanged();
                } else {
                    openPlayer(position);
                }
            }
        });
        listView.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= listData.size()) return false;
                if (!selectionMode) {
                    selectionMode = true;
                    selected.clear();
                }
                selected.add(listData.get(position).key);
                updateSummary();
                adapter.notifyDataSetChanged();
                return true;
            }
        });
        groupSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (!spinnerReady) return;
                currentGroupIndex = position;
                exitSelectionIfAny();
                applyFilter();
            }
            public void onNothingSelected(AdapterView<?> parent) { }
        });
        groups.addAll(LegacyStore.loadGroups(this));
        dirs.addAll(LegacyStore.loadDirs(this));
        refreshSpinner();
        LegacySplash.play(this, savedInstanceState == null);
    }

    @Override
    protected void onDestroy() {
        LegacySplash.cancel();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        scanAll();
        applyFilter();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && selectionMode) {
            exitSelection();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    // ---------- 菜单（带菜单键的老设备可用，新设备用屏幕按钮） ----------

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 0, "新建分组");
        menu.add(0, 2, 1, "添加目录");
        menu.add(0, 8, 2, "导入视频");
        menu.add(0, 3, 3, "重命名分组");
        menu.add(0, 4, 4, "删除分组");
        menu.add(0, 5, 5, "刷新");
        menu.add(0, 6, 6, "移出所选（仅本组隐藏）");
        menu.add(0, 7, 7, "恢复隐藏");
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        boolean hasGroup = currentGroup() != null;
        menu.findItem(8).setVisible(hasGroup && LegacyStore.sdkInt() >= 19);
        menu.findItem(3).setVisible(hasGroup);
        menu.findItem(4).setVisible(hasGroup);
        menu.findItem(6).setVisible(selectionMode && selected.size() > 0);
        menu.findItem(7).setVisible(hasGroup);
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case 1: promptGroupName("新建分组", "", -1); return true;
            case 2: promptAddDir(); return true;
            case 8: startImport(); return true;
            case 3: if (currentGroup() != null) promptGroupName("重命名分组", currentGroup().name, currentGroup().id); return true;
            case 4: confirmDeleteGroup(); return true;
            case 5: scanAll(); applyFilter(); Toast.makeText(this, "已刷新", Toast.LENGTH_SHORT).show(); return true;
            case 6: removeSelectedFromGroup(); return true;
            case 7: restoreHidden(); return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /** 新设备没有实体菜单键：用对话框列出「更多」操作。 */
    private void showMoreDialog() {
        LegacyStore.Group g = currentGroup();
        ArrayList<String> labels = new ArrayList<String>();
        final ArrayList<Integer> ids = new ArrayList<Integer>();
        if (g != null) {
            labels.add("重命名分组"); ids.add(3);
            labels.add("删除分组"); ids.add(4);
            labels.add("恢复隐藏"); ids.add(7);
        }
        if (selectionMode && selected.size() > 0) {
            labels.add("移出所选（仅本组隐藏）"); ids.add(6);
        }
        if (labels.size() == 0) {
            Toast.makeText(this, "先新建分组 / 添加目录", Toast.LENGTH_SHORT).show();
            return;
        }
        CharSequence[] arr = labels.toArray(new CharSequence[0]);
        new AlertDialog.Builder(this)
                .setTitle("更多")
                .setItems(arr, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        int id = ids.get(which);
                        if (id == 3 && currentGroup() != null) promptGroupName("重命名分组", currentGroup().name, currentGroup().id);
                        else if (id == 4) confirmDeleteGroup();
                        else if (id == 6) removeSelectedFromGroup();
                        else if (id == 7) restoreHidden();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------- 分组 / 目录 / 导入 ----------

    private LegacyStore.Group currentGroup() {
        if (currentGroupIndex < 0 || currentGroupIndex >= groups.size()) return null;
        return groups.get(currentGroupIndex);
    }

    private void refreshSpinner() {
        spinnerReady = false;
        ArrayList<String> names = new ArrayList<String>();
        for (int i = 0; i < groups.size(); i++) names.add(groups.get(i).name);
        ArrayAdapter<String> a = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, names);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        groupSpinner.setAdapter(a);
        if (groups.size() == 0) {
            currentGroupIndex = -1;
        } else {
            if (currentGroupIndex < 0 || currentGroupIndex >= groups.size()) currentGroupIndex = 0;
            groupSpinner.setSelection(currentGroupIndex);
        }
        spinnerReady = true;
    }

    private void promptGroupName(final String title, String initial, final long renameId) {
        final EditText edit = new EditText(this);
        edit.setText(initial);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(edit)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String name = edit.getText().toString().trim();
                        if (name.length() == 0) {
                            Toast.makeText(LegacyMainActivity.this, "请输入分组名称", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        for (int i = 0; i < groups.size(); i++) {
                            if (groups.get(i).id != renameId && groups.get(i).name.equals(name)) {
                                Toast.makeText(LegacyMainActivity.this, "已有同名分组", Toast.LENGTH_SHORT).show();
                                return;
                            }
                        }
                        if (renameId >= 0) {
                            for (int i = 0; i < groups.size(); i++) {
                                if (groups.get(i).id == renameId) {
                                    groups.get(i).name = name;
                                    LegacyStore.saveGroups(LegacyMainActivity.this, groups);
                                    refreshSpinner();
                                    applyFilter();
                                    return;
                                }
                            }
                        } else {
                            LegacyStore.Group g = new LegacyStore.Group();
                            g.id = System.currentTimeMillis();
                            g.name = name;
                            groups.add(g);
                            LegacyStore.saveGroups(LegacyMainActivity.this, groups);
                            currentGroupIndex = groups.size() - 1;
                            refreshSpinner();
                            applyFilter();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmDeleteGroup() {
        final LegacyStore.Group g = currentGroup();
        if (g == null) return;
        new AlertDialog.Builder(this)
                .setTitle("删除分组")
                .setMessage("删除分组「" + g.name + "」？视频文件不会被删除。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        groups.remove(currentGroupIndex);
                        if (currentGroupIndex >= groups.size()) currentGroupIndex = groups.size() - 1;
                        ArrayList<LegacyStore.Dir> keep = new ArrayList<LegacyStore.Dir>();
                        for (int i = 0; i < dirs.size(); i++) if (dirs.get(i).groupId != g.id) keep.add(dirs.get(i));
                        dirs.clear();
                        dirs.addAll(keep);
                        LegacyStore.saveGroups(LegacyMainActivity.this, groups);
                        LegacyStore.saveDirs(LegacyMainActivity.this, dirs);
                        refreshSpinner();
                        scanAll();
                        applyFilter();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void promptAddDir() {
        LegacyStore.Group g = currentGroup();
        if (g == null) {
            Toast.makeText(this, "请先新建分组", Toast.LENGTH_SHORT).show();
            return;
        }
        final EditText edit = new EditText(this);
        edit.setText("/sdcard");
        new AlertDialog.Builder(this)
                .setTitle("添加目录（该分组将读取此目录视频）")
                .setView(edit)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String path = edit.getText().toString().trim();
                        if (path.length() == 0) return;
                        File f = new File(path);
                        if (!f.exists() || !f.isDirectory()) {
                            Toast.makeText(LegacyMainActivity.this, "目录不存在", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        LegacyStore.Group g2 = currentGroup();
                        if (g2 == null) return;
                        for (int i = 0; i < dirs.size(); i++) {
                            if (dirs.get(i).path.equals(path)) {
                                dirs.get(i).groupId = g2.id;
                                LegacyStore.saveDirs(LegacyMainActivity.this, dirs);
                                scanAll();
                                applyFilter();
                                return;
                            }
                        }
                        LegacyStore.Dir dir = new LegacyStore.Dir();
                        dir.path = path;
                        dir.groupId = g2.id;
                        dirs.add(dir);
                        LegacyStore.saveDirs(LegacyMainActivity.this, dirs);
                        scanAll();
                        applyFilter();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 多选导入视频文件（系统文件选择器，API 19 / Android 4.4 起支持），加入当前分组。 */
    private void startImport() {
        if (LegacyStore.sdkInt() < 19) {
            Toast.makeText(this, "该系统版本没有文件选择器，请用「添加目录」", Toast.LENGTH_SHORT).show();
            return;
        }
        if (currentGroup() == null) {
            Toast.makeText(this, "请先新建分组", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("video/*");
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(intent, REQ_IMPORT);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_IMPORT || resultCode != RESULT_OK || data == null) return;
        LegacyStore.Group g = currentGroup();
        if (g == null) return;
        ArrayList<Uri> uris = new ArrayList<Uri>();
        try {
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri u = clip.getItemAt(i).getUri();
                    if (u != null) uris.add(u);
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
        } catch (Exception e) {
        }
        int added = 0;
        for (int i = 0; i < uris.size(); i++) {
            Uri u = uris.get(i);
            try {
                getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception e) {
            }
            String s = u.toString();
            boolean exists = false;
            for (int j = 0; j < g.entries.size(); j++) {
                if (g.entries.get(j).uri.equals(s)) { exists = true; break; }
            }
            if (!exists) {
                LegacyStore.Entry en = new LegacyStore.Entry();
                en.uri = s;
                String[] ns = queryNameSize(u);
                String title = ns[0].length() > 0 ? ns[0] : (u.getLastPathSegment() != null ? u.getLastPathSegment() : "视频");
                int dot = title.lastIndexOf('.');
                if (dot > 0) title = title.substring(0, dot);
                en.title = title;
                try { en.size = Long.parseLong(ns[1]); } catch (Exception ex) { en.size = 0; }
                g.entries.add(en);
                added++;
            }
        }
        if (added > 0) {
            LegacyStore.saveGroups(this, groups);
            applyFilter();
            Toast.makeText(this, "已导入 " + added + " 个视频到「" + g.name + "」", Toast.LENGTH_SHORT).show();
        }
    }

    private void removeSelectedFromGroup() {
        LegacyStore.Group g = currentGroup();
        if (g == null || selected.size() == 0) return;
        for (String p : selected) if (!g.hidden.contains(p)) g.hidden.add(p);
        LegacyStore.saveGroups(this, groups);
        int count = selected.size();
        exitSelection();
        applyFilter();
        Toast.makeText(this, "已从本组移出 " + count + " 个视频", Toast.LENGTH_SHORT).show();
    }

    private void restoreHidden() {
        LegacyStore.Group g = currentGroup();
        if (g == null) return;
        g.hidden.clear();
        LegacyStore.saveGroups(this, groups);
        applyFilter();
        Toast.makeText(this, "已恢复隐藏的显示", Toast.LENGTH_SHORT).show();
    }

    // ---------- 扫描 / 展示 ----------

    private void scanAll() {
        scanned.clear();
        for (int i = 0; i < dirs.size(); i++) {
            LegacyStore.Dir d = dirs.get(i);
            File root = new File(d.path);
            if (root.exists() && root.isDirectory()) {
                ArrayList<Item> list = scanned.get(d.groupId);
                if (list == null) {
                    list = new ArrayList<Item>();
                    scanned.put(d.groupId, list);
                }
                collect(root, list, 0);
            }
        }
    }

    private void collect(File dir, ArrayList<Item> out, int depth) {
        if (depth > 12) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (int i = 0; i < files.length; i++) {
            File f = files[i];
            if (f.isDirectory()) {
                collect(f, out, depth + 1);
            } else if (isVideo(f.getName())) {
                String p = f.getAbsolutePath();
                boolean exists = false;
                for (int j = 0; j < out.size(); j++) {
                    if (out.get(j).key.equals(p)) { exists = true; break; }
                }
                if (!exists) {
                    Item it = new Item();
                    it.key = p;
                    it.title = titleOf(f.getName());
                    it.size = f.length();
                    it.isUri = false;
                    out.add(it);
                }
            }
        }
    }

    private boolean isVideo(String name) {
        String n = name.toLowerCase();
        for (int i = 0; i < VIDEO_EXT.length; i++) if (n.endsWith(VIDEO_EXT[i])) return true;
        return false;
    }

    private void applyFilter() {
        listData.clear();
        LegacyStore.Group g = currentGroup();
        if (g != null) {
            ArrayList<Item> files = scanned.get(g.id);
            String q = searchInput.getText().toString().trim().toLowerCase();
            if (files != null) {
                for (int i = 0; i < files.size(); i++) {
                    Item it = files.get(i);
                    if (g.hidden.contains(it.key)) continue;
                    if (q.length() > 0 && !it.title.toLowerCase().contains(q)) continue;
                    listData.add(it);
                }
            }
            boolean titleFixed = false;
            for (int i = 0; i < g.entries.size(); i++) {
                LegacyStore.Entry en = g.entries.get(i);
                // 旧版导入时把文档 ID 当标题了（含 "/" 或 "primary:" 开头）：重新查真实显示名并补大小
                if (en.title.length() == 0 || en.title.indexOf('/') >= 0 || en.title.startsWith("primary:")) {
                    String[] ns = queryNameSize(Uri.parse(en.uri));
                    if (ns[0].length() > 0) {
                        String t = ns[0];
                        int dot = t.lastIndexOf('.');
                        if (dot > 0) t = t.substring(0, dot);
                        en.title = t;
                        titleFixed = true;
                    }
                    try {
                        if (en.size == 0) en.size = Long.parseLong(ns[1]);
                        titleFixed = true;
                    } catch (Exception ex) {
                    }
                }
                if (g.hidden.contains(en.uri)) continue;
                if (q.length() > 0 && !en.title.toLowerCase().contains(q)) continue;
                boolean exists = false;
                for (int j = 0; j < listData.size(); j++) {
                    if (listData.get(j).key.equals(en.uri)) { exists = true; break; }
                }
                if (!exists) {
                    Item it = new Item();
                    it.key = en.uri;
                    it.title = en.title;
                    it.size = en.size;
                    it.isUri = true;
                    listData.add(it);
                }
            }
            if (titleFixed) LegacyStore.saveGroups(this, groups);
            Collections.sort(listData, new Comparator<Item>() {
                public int compare(Item a, Item b) {
                    return a.title.compareToIgnoreCase(b.title);
                }
            });
        }
        adapter.notifyDataSetChanged();
        updateSummary();
    }

    private void updateSummary() {
        LegacyStore.Group g = currentGroup();
        if (g == null) {
            summary.setText("还没有分组：点「新建分组」，再「添加目录」或「导入视频」");
        } else if (selectionMode) {
            summary.setText("已选 " + selected.size() + " 项（「更多」→ 移出所选；返回键取消）");
        } else {
            summary.setText("分组「" + g.name + "」· " + listData.size() + " 个视频");
        }
    }

    private void exitSelectionIfAny() {
        if (selectionMode) exitSelection();
    }

    private void exitSelection() {
        selectionMode = false;
        selected.clear();
        adapter.notifyDataSetChanged();
        updateSummary();
    }

    // ---------- 缩略图 / 时长 / 标题 ----------

    private void requestInfo(final Item it) {
        if (infoCache.containsKey(it.key) || infoLoading.contains(it.key)) return;
        infoLoading.add(it.key);
        final android.content.Context app = getApplicationContext();
        thumbPool.execute(new Runnable() {
            public void run() {
                final LegacyThumbs.Info info = LegacyThumbs.load(app, it.key, it.isUri);
                uiHandler.post(new Runnable() {
                    public void run() {
                        infoLoading.remove(it.key);
                        infoCache.put(it.key, info);
                        if (!isFinishing()) adapter.notifyDataSetChanged();
                    }
                });
            }
        });
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private static String durationOf(long ms) {
        long total = ms / 1000;
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;
        if (h > 0) return h + ":" + two(m) + ":" + two(s);
        return two(m) + ":" + two(s);
    }

    private static String two(long v) {
        return v < 10 ? "0" + v : "" + v;
    }

    /** 查询 content URI 的显示名与大小（ContentResolver.query + _display_name/_size 列名，API 1 可用）。 */
    private String[] queryNameSize(Uri u) {
        String[] r = new String[]{"", "0"};
        Cursor c = null;
        try {
            c = getContentResolver().query(u, new String[]{"_display_name", "_size"}, null, null, null);
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex("_display_name");
                if (ni >= 0 && !c.isNull(ni)) r[0] = c.getString(ni);
                int si = c.getColumnIndex("_size");
                if (si >= 0 && !c.isNull(si)) r[1] = "" + c.getLong(si);
            }
        } catch (Exception e) {
        } finally {
            if (c != null) try { c.close(); } catch (Exception e) { }
        }
        return r;
    }

    private void openPlayer(int position) {
        ArrayList<String> paths = new ArrayList<String>();
        ArrayList<String> titles = new ArrayList<String>();
        for (int i = 0; i < listData.size(); i++) {
            paths.add(listData.get(i).key);
            titles.add(listData.get(i).title);
        }
        Intent intent = new Intent(this, LegacyPlayerActivity.class);
        intent.putStringArrayListExtra("paths", paths);
        intent.putStringArrayListExtra("titles", titles);
        intent.putExtra("index", position);
        startActivity(intent);
    }

    private static String titleOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static String sizeOf(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double v = bytes;
        String[] units = {"KB", "MB", "GB", "TB"};
        int idx = -1;
        while (v >= 1024 && idx < units.length - 1) { v /= 1024; idx++; }
        return Math.round(v * 10) / 10.0 + " " + units[idx];
    }
}
