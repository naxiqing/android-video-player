package com.videoplayer.legacy;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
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
import android.widget.EditText;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileFilter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;

/**
 * 经典版主界面（只使用 API 1 起就有的控件/接口）：
 * 分组 Spinner + 目录绑定 + 搜索 + 长按多选「移出所选（仅本组隐藏）」。
 */
public class LegacyMainActivity extends Activity {

    private static final String[] VIDEO_EXT = {
            ".mp4", ".3gp", ".3g2", ".mkv", ".avi", ".mov", ".flv", ".ts",
            ".wmv", ".webm", ".m4v", ".mpg", ".mpeg", ".rmvb", ".rm"
    };

    private EditText searchInput;
    private Spinner groupSpinner;
    private TextView summary;
    private ListView listView;
    private final ArrayList<LegacyStore.Group> groups = new ArrayList<LegacyStore.Group>();
    private final ArrayList<LegacyStore.Dir> dirs = new ArrayList<LegacyStore.Dir>();
    private final HashMap<Long, ArrayList<File>> scanned = new HashMap<Long, ArrayList<File>>();
    private final ArrayList<File> listData = new ArrayList<File>();
    private final HashSet<String> selected = new HashSet<String>();
    private int currentGroupIndex = -1;
    private boolean selectionMode = false;
    private boolean spinnerReady = false;

    private final BaseAdapter adapter = new BaseAdapter() {
        public int getCount() { return listData.size(); }
        public Object getItem(int position) { return listData.get(position); }
        public long getItemId(int position) { return position; }
        public View getView(int position, View convertView, ViewGroup parent) {
            TextView tv = (TextView) (convertView != null ? convertView : new TextView(LegacyMainActivity.this));
            File f = listData.get(position);
            String prefix = "";
            if (selectionMode) {
                prefix = selected.contains(f.getAbsolutePath()) ? "[✓] " : "[   ] ";
            }
            tv.setText(prefix + titleOf(f) + "\n" + sizeOf(f));
            tv.setTextSize(15);
            tv.setPadding(12, 10, 12, 10);
            return tv;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        searchInput = (EditText) findViewById(R.id.searchInput);
        groupSpinner = (Spinner) findViewById(R.id.groupSpinner);
        summary = (TextView) findViewById(R.id.summary);
        listView = (ListView) findViewById(R.id.listView);
        listView.setAdapter(adapter);
        searchInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) { applyFilter(); }
        });
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= listData.size()) return;
                File f = listData.get(position);
                if (selectionMode) {
                    String p = f.getAbsolutePath();
                    if (!selected.remove(p)) selected.add(p);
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
                selected.add(listData.get(position).getAbsolutePath());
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

    // ---------- 菜单 ----------

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 0, "新建分组");
        menu.add(0, 2, 1, "添加目录");
        menu.add(0, 3, 2, "重命名分组");
        menu.add(0, 4, 3, "删除分组");
        menu.add(0, 5, 4, "刷新");
        menu.add(0, 6, 5, "移出所选（仅本组隐藏）");
        menu.add(0, 7, 6, "恢复隐藏");
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        boolean hasGroup = currentGroup() != null;
        menu.findItem(2).setVisible(hasGroup);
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
            case 3: if (currentGroup() != null) promptGroupName("重命名分组", currentGroup().name, currentGroup().id); return true;
            case 4: confirmDeleteGroup(); return true;
            case 5: scanAll(); applyFilter(); Toast.makeText(this, "已刷新", Toast.LENGTH_SHORT).show(); return true;
            case 6: removeSelectedFromGroup(); return true;
            case 7: restoreHidden(); return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // ---------- 分组 / 目录 ----------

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
                        LegacyStore.Group g = currentGroup();
                        if (g == null) return;
                        for (int i = 0; i < dirs.size(); i++) {
                            if (dirs.get(i).path.equals(path)) {
                                dirs.get(i).groupId = g.id;
                                LegacyStore.saveDirs(LegacyMainActivity.this, dirs);
                                scanAll();
                                applyFilter();
                                return;
                            }
                        }
                        LegacyStore.Dir dir = new LegacyStore.Dir();
                        dir.path = path;
                        dir.groupId = g.id;
                        dirs.add(dir);
                        LegacyStore.saveDirs(LegacyMainActivity.this, dirs);
                        scanAll();
                        applyFilter();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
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
                ArrayList<File> list = scanned.get(d.groupId);
                if (list == null) {
                    list = new ArrayList<File>();
                    scanned.put(d.groupId, list);
                }
                collect(root, list, 0);
            }
        }
    }

    private void collect(File dir, ArrayList<File> out, int depth) {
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
                    if (out.get(j).getAbsolutePath().equals(p)) { exists = true; break; }
                }
                if (!exists) out.add(f);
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
            ArrayList<File> files = scanned.get(g.id);
            String q = searchInput.getText().toString().trim().toLowerCase();
            if (files != null) {
                for (int i = 0; i < files.size(); i++) {
                    File f = files.get(i);
                    if (g.hidden.contains(f.getAbsolutePath())) continue;
                    if (q.length() > 0 && !titleOf(f).toLowerCase().contains(q)) continue;
                    listData.add(f);
                }
            }
            Collections.sort(listData, new Comparator<File>() {
                public int compare(File a, File b) {
                    return titleOf(a).compareToIgnoreCase(titleOf(b));
                }
            });
        }
        adapter.notifyDataSetChanged();
        updateSummary();
    }

    private void updateSummary() {
        LegacyStore.Group g = currentGroup();
        if (g == null) {
            summary.setText("还没有分组：菜单 →「新建分组」后再「添加目录」");
        } else if (selectionMode) {
            summary.setText("已选 " + selected.size() + " 项（再点菜单可移出；返回键取消）");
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

    private void openPlayer(int position) {
        ArrayList<String> paths = new ArrayList<String>();
        ArrayList<String> titles = new ArrayList<String>();
        for (int i = 0; i < listData.size(); i++) {
            paths.add(listData.get(i).getAbsolutePath());
            titles.add(titleOf(listData.get(i)));
        }
        Intent intent = new Intent(this, LegacyPlayerActivity.class);
        intent.putStringArrayListExtra("paths", paths);
        intent.putStringArrayListExtra("titles", titles);
        intent.putExtra("index", position);
        startActivity(intent);
    }

    private static String titleOf(File f) {
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    private static String sizeOf(File f) {
        long bytes = f.length();
        if (bytes < 1024) return bytes + " B";
        double v = bytes;
        String[] units = {"KB", "MB", "GB", "TB"};
        int idx = -1;
        while (v >= 1024 && idx < units.length - 1) { v /= 1024; idx++; }
        return Math.round(v * 10) / 10.0 + " " + units[idx];
    }
}
