package com.arpanjot.filerescue;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.documentfile.provider.DocumentFile;

import rikka.shizuku.Shizuku;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends Activity {
    static final String PREFS = "fr";
    private static final int REQ_DEST = 1, REQ_UNLOCK = 2, REQ_CUSTOM = 3;

    /** One file found inside the chosen app. */
    static final class Item {
        final String name, type, label, app;
        final long size, modified;
        final File file;   // set when readable as a normal file
        final Uri uri;     // set when reached through an unlocked folder
        String shellPath;  // set when reached through Shizuku
        boolean checked;

        Item(String name, String type, String label, String app, long size, long modified, File file, Uri uri) {
            this.name = name; this.type = type; this.label = label; this.app = app;
            this.size = size; this.modified = modified; this.file = file; this.uri = uri;
        }
    }

    private SharedPreferences prefs;
    private Source source;
    private final List<Item> items = new ArrayList<>();
    private final List<Item> shown = new ArrayList<>();
    private String note = "";
    private boolean busy;

    private ListView list;
    private TextView tvInfo, tvStatus;
    private Button btnPerm, btnUnlock;
    private EditText etSearch;
    private CheckBox cbPdf, cbVideo, cbAudio, cbImage, cbDoc;
    private boolean askedShizuku;

    private final Shizuku.OnRequestPermissionResultListener shizukuListener = (code, result) ->
        runOnUiThread(() -> {
            if (result == PackageManager.PERMISSION_GRANTED) scan();
        });

    @Override
    protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuListener);
        super.onDestroy();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Shizuku.addRequestPermissionResultListener(shizukuListener);
        setContentView(R.layout.activity_main);
        setTitle("File Rescue  v" + BuildConfig.VERSION_NAME);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        list = findViewById(R.id.list);
        tvInfo = findViewById(R.id.tvInfo);
        tvStatus = findViewById(R.id.tvStatus);
        btnPerm = findViewById(R.id.btnPerm);
        btnUnlock = findViewById(R.id.btnUnlock);
        etSearch = findViewById(R.id.etSearch);
        cbPdf = findViewById(R.id.cbPdf);
        cbVideo = findViewById(R.id.cbVideo);
        cbAudio = findViewById(R.id.cbAudio);
        cbImage = findViewById(R.id.cbImage);
        cbDoc = findViewById(R.id.cbDoc);

        btnPerm.setOnClickListener(v -> askStoragePermission());
        findViewById(R.id.btnApp).setOnClickListener(v -> pickApp());
        findViewById(R.id.btnDest).setOnClickListener(v ->
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_DEST));
        findViewById(R.id.btnScan).setOnClickListener(v -> scan());
        btnUnlock.setOnClickListener(v -> unlock());
        findViewById(R.id.btnAll).setOnClickListener(v -> toggleAll());
        findViewById(R.id.btnSave).setOnClickListener(v -> saveSelected());
        findViewById(R.id.btnUpdate).setOnClickListener(v -> Updater.check(this, true));
        list.setOnItemClickListener((p, v, pos, id) -> {
            shown.get(pos).checked = list.isItemChecked(pos);
            showCount();
        });
        etSearch.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            public void onTextChanged(CharSequence s, int a, int c, int d) { }
            public void afterTextChanged(Editable s) { refreshList(); }
        });
        tvStatus.setText("Pick an app, choose a save folder, then Scan.\nTip: in any app you can also tap Share → \"Save with File Rescue\".");
        Updater.check(this, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        btnPerm.setVisibility(hasStorage() ? View.GONE : View.VISIBLE);
        showInfo();
    }

    // ---------- permissions ----------

    private boolean hasStorage() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void askStoragePermission() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
        } else {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, 9);
        }
    }

    // ---------- choosing source and destination ----------

    private void showInfo() {
        String dest = prefs.getString("dest", null);
        String destName = "(not chosen)";
        if (dest != null) {
            DocumentFile d = DocumentFile.fromTreeUri(this, Uri.parse(dest));
            if (d != null && d.getName() != null) destName = d.getName();
        }
        tvInfo.setText("From: " + (source == null ? "(not chosen)" : source.name) + "\nSave to: " + destName
            + "  (sorted into <app>/<type> folders)");
    }

    private void pickApp() {
        PackageManager pm = getPackageManager();
        List<Source> opts = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Source s : Source.KNOWN) {
            opts.add(s);
            if (s.pkg != null) seen.add(s.pkg);
        }
        List<Source> others = new ArrayList<>();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo r : pm.queryIntentActivities(launcher, 0)) {
            String p = r.activityInfo.packageName;
            if (p.equals(getPackageName()) || !seen.add(p)) continue;
            others.add(Source.generic(r.loadLabel(pm).toString(), p));
        }
        Collections.sort(others, (x, y) -> x.name.compareToIgnoreCase(y.name));
        opts.addAll(others);

        String[] names = new String[opts.size() + 1];
        for (int i = 0; i < opts.size(); i++) names[i] = opts.get(i).name;
        names[opts.size()] = "Other folder…";
        new AlertDialog.Builder(this)
            .setTitle("Which app has the files?")
            .setItems(names, (d, w) -> {
                if (w == opts.size()) {
                    startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_CUSTOM);
                } else {
                    source = opts.get(w);
                    showInfo();
                    scan();
                }
            })
            .show();
    }

    /**
     * Get into <app>'s private Android/data folder. Shizuku works on every Android version;
     * Android's own folder picker only allows it on Android 11–12.
     */
    private void unlock() {
        if (source == null || source.pkg == null) return;
        if (Shell.allowed()) { scan(); return; }
        if (Shell.running()) {
            try { Shizuku.requestPermission(1); } catch (Throwable ignored) { }
            return;   // the permission listener rescans when you tap Allow
        }
        AlertDialog.Builder dlg = new AlertDialog.Builder(this)
            .setTitle("Unlock hidden folders")
            .setMessage("Android hides " + source.name + "'s downloads in a private folder. To read it automatically:\n\n"
                + "1. Install the free app Shizuku (button below).\n"
                + "2. Open Shizuku → \"Start via Wireless debugging\" and follow its steps (redo after each phone restart).\n"
                + "3. Come back here and tap Scan, then Allow.\n\n"
                + "No setup? Open the file in " + source.name + ", tap Share → \"Save with File Rescue\".")
            .setPositiveButton("Get Shizuku", (d, w) -> openShizuku())
            .setNegativeButton("Cancel", null);
        if (Build.VERSION.SDK_INT <= 32) {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents", "primary:Android/data/" + source.pkg));
            dlg.setNeutralButton("Use Android picker", (d, w) -> {
                Toast.makeText(this, "Tap \"Use this folder\" → Allow", Toast.LENGTH_LONG).show();
                startActivityForResult(i, REQ_UNLOCK);
            });
        }
        dlg.show();
    }

    private void openShizuku() {
        Intent open = getPackageManager().getLaunchIntentForPackage(Shell.SHIZUKU_PKG);
        if (open != null) { startActivity(open); return; }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + Shell.SHIZUKU_PKG)));
        } catch (Exception e) {
            startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=" + Shell.SHIZUKU_PKG)));
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | (req == REQ_DEST ? Intent.FLAG_GRANT_WRITE_URI_PERMISSION : 0);
        try {
            getContentResolver().takePersistableUriPermission(u, flags);
        } catch (SecurityException e) {
            Toast.makeText(this, "Android refused access to that folder", Toast.LENGTH_LONG).show();
            return;
        }
        if (req == REQ_DEST) {
            prefs.edit().putString("dest", u.toString()).apply();
            showInfo();
        } else if (req == REQ_UNLOCK && source != null) {
            prefs.edit().putString("tree_" + source.pkg, u.toString()).apply();
            scan();
        } else if (req == REQ_CUSTOM) {
            DocumentFile d = DocumentFile.fromTreeUri(this, u);
            source = Source.custom(d != null && d.getName() != null ? d.getName() : "Folder", u);
            showInfo();
            scan();
        }
    }

    // ---------- scanning ----------

    private Set<String> selectedTypes() {
        Set<String> t = new HashSet<>();
        if (cbPdf.isChecked()) t.add(Saver.PDF);
        if (cbVideo.isChecked()) t.add(Saver.VIDEO);
        if (cbAudio.isChecked()) t.add(Saver.AUDIO);
        if (cbImage.isChecked()) t.add(Saver.IMAGE);
        if (cbDoc.isChecked()) t.add(Saver.DOC);
        return t;
    }

    private boolean installed(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void scan() {
        if (source == null) { pickApp(); return; }
        if (busy) return;
        if (!hasStorage() && source.tree == null) {
            Toast.makeText(this, "Grant storage access first", Toast.LENGTH_LONG).show();
            askStoragePermission();
            return;
        }
        Set<String> types = selectedTypes();
        if (types.isEmpty()) { Toast.makeText(this, "Tick at least one file type", Toast.LENGTH_SHORT).show(); return; }
        busy = true;
        final Source s = source;
        btnUnlock.setVisibility(View.GONE);
        tvStatus.setText("Scanning " + s.name + "…");
        new Thread(() -> {
            List<Item> found = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            boolean blocked = false;
            File root = Environment.getExternalStorageDirectory();
            for (String p : s.paths) {
                if (p.startsWith("Android/data/") && Build.VERSION.SDK_INT >= 30) {
                    String t = prefs.getString("tree_" + s.pkg, null);
                    DocumentFile d = t == null ? null : DocumentFile.fromTreeUri(this, Uri.parse(t));
                    if (d != null && d.canRead()) walkDoc(d, s.name, types, found, seen, 0);
                    else if (Shell.allowed()) shellWalk(new File(root, p).getAbsolutePath(), s.name, types, found, seen);
                    else if (installed(s.pkg)) blocked = true;
                    continue;
                }
                File f = new File(root, p);
                if (f.isDirectory()) walk(f, s.name, types, found, seen, 0);
            }
            if (s.tree != null) {
                DocumentFile d = DocumentFile.fromTreeUri(this, s.tree);
                if (d != null) walkDoc(d, s.name, types, found, seen, 0);
            }
            Collections.sort(found, (x, y) -> Long.compare(y.modified, x.modified));
            final boolean bl = blocked;
            runOnUiThread(() -> {
                busy = false;
                items.clear();
                items.addAll(found);
                note = bl ? "\nSome of " + s.name + "'s files are in a hidden folder — tap \"Unlock hidden folder\"." : "";
                btnUnlock.setVisibility(bl ? View.VISIBLE : View.GONE);
                refreshList();
                // Shizuku is on but not yet allowed for us: ask once, then the scan reruns by itself.
                if (bl && Shell.running() && !askedShizuku) {
                    askedShizuku = true;
                    try { Shizuku.requestPermission(1); } catch (Throwable ignored) { }
                }
            });
        }).start();
    }

    private void walk(File dir, String app, Set<String> types, List<Item> out, Set<String> seen, int depth) {
        File[] files = dir.listFiles();
        if (files == null || depth > 15) return;
        for (File f : files) {
            if (f.isDirectory()) walk(f, app, types, out, seen, depth + 1);
            else add(f.getName(), f.length(), f.lastModified(), dir.getName(), f, null, app, types, out, seen);
        }
    }

    private void walkDoc(DocumentFile dir, String app, Set<String> types, List<Item> out, Set<String> seen, int depth) {
        if (depth > 15) return;
        for (DocumentFile f : dir.listFiles()) {
            if (f.isDirectory()) walkDoc(f, app, types, out, seen, depth + 1);
            else if (f.getName() != null)
                add(f.getName(), f.length(), f.lastModified(), dir.getName(), null, f.getUri(), app, types, out, seen);
        }
    }

    private void shellWalk(String dir, String app, Set<String> types, List<Item> out, Set<String> seen) {
        for (String[] f : Shell.listFiles(dir)) {
            try {
                File path = new File(f[2]);
                Item it = add(path.getName(), Long.parseLong(f[0]), Long.parseLong(f[1]) * 1000,
                    path.getParentFile() == null ? "" : path.getParentFile().getName(), null, null, app, types, out, seen);
                if (it != null) it.shellPath = f[2];
            } catch (NumberFormatException ignored) { }
        }
    }

    private Item add(String name, long size, long modified, String folder, File file, Uri uri,
                     String app, Set<String> types, List<Item> out, Set<String> seen) {
        String type = Saver.typeOf(name);
        if (type == null || !types.contains(type) || size <= 0) return null;
        if (!seen.add(name + "|" + size)) return null;   // same file found in two places
        String label = name + "\n" + Formatter.formatShortFileSize(this, size) + " · " + type + " · in " + folder;
        Item it = new Item(name, type, label, app, size, modified, file, uri);
        out.add(it);
        return it;
    }

    // ---------- list & selection ----------

    private void refreshList() {
        String q = etSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
        shown.clear();
        List<String> labels = new ArrayList<>();
        for (Item it : items) {
            if (q.isEmpty() || it.name.toLowerCase(Locale.ROOT).contains(q)) {
                shown.add(it);
                labels.add(it.label);
            }
        }
        list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_multiple_choice, labels));
        for (int i = 0; i < shown.size(); i++) list.setItemChecked(i, shown.get(i).checked);
        showCount();
    }

    private void showCount() {
        int sel = 0;
        for (Item it : items) if (it.checked) sel++;
        tvStatus.setText("Found " + items.size() + " files"
            + (shown.size() != items.size() ? " (" + shown.size() + " match search)" : "")
            + " · " + sel + " selected — tap files to choose" + note);
    }

    private void toggleAll() {
        boolean all = !shown.isEmpty();
        for (Item it : shown) all &= it.checked;
        for (Item it : shown) it.checked = !all;
        refreshList();
    }

    // ---------- saving ----------

    private void saveSelected() {
        String dest = prefs.getString("dest", null);
        if (dest == null) {
            Toast.makeText(this, "Choose the folder to save into first", Toast.LENGTH_LONG).show();
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_DEST);
            return;
        }
        List<Item> sel = new ArrayList<>();
        for (Item it : items) if (it.checked) sel.add(it);
        if (sel.isEmpty()) { Toast.makeText(this, "Tap the files you want first", Toast.LENGTH_SHORT).show(); return; }
        if (busy) return;
        busy = true;
        new Thread(() -> {
            int ok = 0, skip = 0, fail = 0;
            for (int i = 0; i < sel.size(); i++) {
                Item it = sel.get(i);
                final String progress = "Saving " + (i + 1) + "/" + sel.size() + ": " + it.name;
                runOnUiThread(() -> tvStatus.setText(progress));
                try {
                    InputStream in = it.file != null ? new FileInputStream(it.file)
                        : it.shellPath != null ? Shell.open(it.shellPath)
                        : getContentResolver().openInputStream(it.uri);
                    if (Saver.save(this, Uri.parse(dest), it.app, it.name, in)) ok++;
                    else skip++;
                } catch (Exception e) {
                    fail++;
                }
            }
            final String msg = "Saved " + ok + " file(s)."
                + (skip > 0 ? "\n" + skip + " were already saved there." : "")
                + (fail > 0 ? "\n" + fail + " failed (try choosing the save folder again)." : "");
            runOnUiThread(() -> {
                busy = false;
                for (Item it : sel) it.checked = false;
                refreshList();
                new AlertDialog.Builder(this).setTitle("Done").setMessage(msg).setPositiveButton("OK", null).show();
            });
        }).start();
    }
}
