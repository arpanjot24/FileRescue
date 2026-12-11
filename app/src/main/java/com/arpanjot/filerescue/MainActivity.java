package com.arpanjot.filerescue;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.documentfile.provider.DocumentFile;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import rikka.shizuku.Shizuku;

public class MainActivity extends AppCompatActivity {
    static final String PREFS = "fr";
    private static final String ALL = "ALL";

    /** Opens a found file for reading, wherever it lives. */
    interface Opener { InputStream open() throws Exception; }
    private static final int REQ_DEST = 1, REQ_UNLOCK = 2, REQ_CUSTOM = 3, REQ_PDF = 4;

    /** One file found inside the chosen app. */
    static final class Item {
        final String name, type, meta, app;
        final long size, modified;
        final File file;   // set when readable as a normal file
        final Uri uri;     // set when reached through an unlocked folder
        String shellPath;  // set when reached through Shizuku
        String saveName;   // set when you renamed it (or the type was detected)
        String autoName;   // name with the detected extension added
        String hint;       // extra line shown under the file
        Opener opener;     // reads the file's bytes
        List<Item> parts;  // for a streaming video: its pieces, in order
        boolean locked;    // pieces are encrypted by the app, so they can't be joined into a playable video
        boolean checked;

        Item(String name, String type, String meta, String app, long size, long modified, File file, Uri uri) {
            this.name = name; this.type = type; this.meta = meta; this.app = app;
            this.size = size; this.modified = modified; this.file = file; this.uri = uri;
        }

        String displayName() { return saveName != null ? saveName : name; }
    }

    /** A row in the "Which app?" list. src == null means "Other folder…". */
    static final class Option {
        final Source src;
        final Drawable icon;
        Option(Source src, Drawable icon) { this.src = src; this.icon = icon; }
        @NonNull @Override public String toString() { return src == null ? "Other folder…" : src.name; }
    }

    private SharedPreferences prefs;
    private Source source;
    private final List<Item> items = new ArrayList<>();
    private final List<Item> shown = new ArrayList<>();
    private final FileAdapter adapter = new FileAdapter();
    private String note = "";
    private boolean busy, scanned, askedShizuku;
    private volatile int checkedCount;

    private TextView tvApp, tvDest, tvStatus, tvEmpty;
    private View emptyView;
    private MaterialButton btnPerm, btnUnlock, btnAll;
    private ExtendedFloatingActionButton fab;
    private LinearProgressIndicator progressScan, progressSave;
    private TextInputEditText etSearch;
    private Chip chipPdf, chipVideo, chipAudio, chipImage, chipDoc, chipAll;

    private final Shizuku.OnRequestPermissionResultListener shizukuListener = (code, result) ->
        runOnUiThread(() -> {
            if (result == PackageManager.PERMISSION_GRANTED) scan();
        });

    @Override
    protected void onCreate(Bundle b) {
        DynamicColors.applyToActivityIfAvailable(this);
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        Shizuku.addRequestPermissionResultListener(shizukuListener);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setSubtitle("v" + BuildConfig.VERSION_NAME);
        toolbar.inflateMenu(R.menu.main);
        toolbar.setOnMenuItemClickListener(m -> {
            if (m.getItemId() == R.id.menu_update) Updater.check(this, true);
            else if (m.getItemId() == R.id.menu_hidden) hiddenFolderMenu();
            else if (m.getItemId() == R.id.menu_unlock_pdf) pickPdfToUnlock();
            else if (m.getItemId() == R.id.menu_help) showHelp();
            return true;
        });

        tvApp = findViewById(R.id.tvApp);
        tvDest = findViewById(R.id.tvDest);
        tvStatus = findViewById(R.id.tvStatus);
        tvEmpty = findViewById(R.id.tvEmpty);
        emptyView = findViewById(R.id.empty);
        btnPerm = findViewById(R.id.btnPerm);
        btnUnlock = findViewById(R.id.btnUnlock);
        btnAll = findViewById(R.id.btnAll);
        fab = findViewById(R.id.fabSave);
        progressScan = findViewById(R.id.progressScan);
        progressSave = findViewById(R.id.progressSave);
        etSearch = findViewById(R.id.etSearch);
        chipPdf = findViewById(R.id.chipPdf);
        chipVideo = findViewById(R.id.chipVideo);
        chipAudio = findViewById(R.id.chipAudio);
        chipImage = findViewById(R.id.chipImage);
        chipDoc = findViewById(R.id.chipDoc);
        chipAll = findViewById(R.id.chipAll);

        RecyclerView list = findViewById(R.id.list);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);

        findViewById(R.id.rowApp).setOnClickListener(v -> pickApp());
        findViewById(R.id.rowDest).setOnClickListener(v -> pickDest());
        findViewById(R.id.btnScan).setOnClickListener(v -> scan());
        btnPerm.setOnClickListener(v -> askStoragePermission());
        btnUnlock.setOnClickListener(v -> hiddenFolderMenu());
        btnAll.setOnClickListener(v -> toggleAll());
        fab.setOnClickListener(v -> {
            List<Item> sel = new ArrayList<>();
            for (Item it : items) if (it.checked) sel.add(it);
            saveItems(sel);
        });
        etSearch.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            public void onTextChanged(CharSequence s, int a, int c, int d) { }
            public void afterTextChanged(Editable s) { refreshList(); }
        });
        View.OnClickListener rescan = v -> { if (source != null) scan(); };
        for (Chip c : new Chip[]{chipPdf, chipVideo, chipAudio, chipImage, chipDoc, chipAll}) c.setOnClickListener(rescan);

        refreshList();
        Updater.check(this, false);
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuListener);
        super.onDestroy();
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
        tvApp.setText(source == null ? "Tap to choose" : source.name);
        String dest = prefs.getString("dest", null);
        String destName = "Tap to choose";
        if (dest != null) {
            DocumentFile d = DocumentFile.fromTreeUri(this, Uri.parse(dest));
            if (d != null && d.getName() != null) destName = d.getName();
        }
        tvDest.setText(destName);
        boolean appSource = source != null && source.pkg != null && Build.VERSION.SDK_INT >= 30;
        btnUnlock.setVisibility(appSource ? View.VISIBLE : View.GONE);
    }

    private void pickDest() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_DEST);
    }

    private void pickApp() {
        Toast.makeText(this, "Loading apps…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            Drawable folder = ContextCompat.getDrawable(this, R.drawable.ic_folder);
            List<Option> opts = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (Source s : Source.KNOWN) {
                if (s.pkg == null) { opts.add(new Option(s, folder)); continue; }
                seen.add(s.pkg);
                try {
                    opts.add(new Option(s, pm.getApplicationIcon(s.pkg)));   // only apps you have installed
                } catch (PackageManager.NameNotFoundException ignored) { }
            }
            List<Option> others = new ArrayList<>();
            Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo r : pm.queryIntentActivities(launcher, 0)) {
                String p = r.activityInfo.packageName;
                if (p.equals(getPackageName()) || !seen.add(p)) continue;
                others.add(new Option(Source.generic(r.loadLabel(pm).toString(), p), r.loadIcon(pm)));
            }
            Collections.sort(others, (x, y) -> x.src.name.compareToIgnoreCase(y.src.name));
            opts.addAll(others);
            opts.add(new Option(null, folder));
            runOnUiThread(() -> showAppPicker(opts));
        }).start();
    }

    private void showAppPicker(List<Option> opts) {
        if (isFinishing()) return;
        ArrayAdapter<Option> ad = new ArrayAdapter<Option>(this, R.layout.item_app, R.id.label, opts) {
            @NonNull @Override
            public View getView(int pos, View cv, @NonNull ViewGroup parent) {
                View v = super.getView(pos, cv, parent);
                Option o = getItem(pos);
                ImageView icon = v.findViewById(R.id.icon);
                icon.setImageDrawable(o == null ? null : o.icon);
                return v;
            }
        };
        new MaterialAlertDialogBuilder(this)
            .setTitle("Which app has the files?")
            .setAdapter(ad, (d, w) -> {
                Option o = opts.get(w);
                if (o.src == null) {
                    startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_CUSTOM);
                } else {
                    source = o.src;
                    askedShizuku = false;
                    showInfo();
                    scan();
                }
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    // ---------- hidden Android/data folders ----------

    private String hiddenTree() {
        return source == null || source.pkg == null ? null : prefs.getString("tree_" + source.pkg, null);
    }

    /** Lets you unlock, re-pick or forget the hidden folder for the chosen app. */
    private void hiddenFolderMenu() {
        if (source == null || source.pkg == null) {
            Toast.makeText(this, "Pick an app first", Toast.LENGTH_SHORT).show();
            return;
        }
        String tree = hiddenTree();
        String current;
        if (tree != null) {
            DocumentFile d = DocumentFile.fromTreeUri(this, Uri.parse(tree));
            current = "Using folder: " + (d != null && d.getName() != null ? d.getName() : tree);
        } else if (Shell.allowed()) {
            current = "Reading it automatically through Shizuku.";
        } else {
            current = "Not unlocked yet.";
        }
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        labels.add(tree == null ? "Choose the hidden folder" : "Reselect hidden folder");
        actions.add(this::chooseHiddenFolder);
        labels.add(Shell.allowed() ? "Use Shizuku (on)" : "Use Shizuku (works on every Android)");
        actions.add(this::useShizuku);
        if (tree != null) {
            labels.add("Forget the selected folder");
            actions.add(this::forgetHiddenFolder);
        }
        new MaterialAlertDialogBuilder(this)
            .setTitle(source.name + " hidden folder")
            .setMessage(current)
            .setItems(labels.toArray(new String[0]), (d, w) -> actions.get(w).run())
            .setNegativeButton("Close", null)
            .show();
    }

    private void chooseHiddenFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents", "primary:Android/data/" + source.pkg));
        String msg = "On the next screen, open the folder you want and tap \"Use this folder\" → Allow.";
        if (Build.VERSION.SDK_INT >= 33)
            msg += "\n\nAndroid 13+ usually blocks Android/data here. If it does, use Shizuku instead.";
        new MaterialAlertDialogBuilder(this)
            .setTitle("Select hidden folder")
            .setMessage(msg)
            .setPositiveButton("Continue", (d, w) -> startActivityForResult(i, REQ_UNLOCK))
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void forgetHiddenFolder() {
        String tree = hiddenTree();
        if (tree == null) return;
        try {
            getContentResolver().releasePersistableUriPermission(Uri.parse(tree), Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) { }
        prefs.edit().remove("tree_" + source.pkg).apply();
        Toast.makeText(this, "Forgot the hidden folder", Toast.LENGTH_SHORT).show();
        scan();
    }

    private void useShizuku() {
        if (Shell.allowed()) { scan(); return; }
        if (Shell.running()) {
            try { Shizuku.requestPermission(1); } catch (Throwable ignored) { }
            return;   // the permission listener rescans when you tap Allow
        }
        new MaterialAlertDialogBuilder(this)
            .setTitle("Set up Shizuku")
            .setMessage("1. Install the free app Shizuku.\n"
                + "2. Open it → \"Start via Wireless debugging\" and follow its steps (redo after each restart).\n"
                + "3. Come back and tap Scan, then Allow.\n\n"
                + "No setup? Open the file in " + source.name + ", tap Share → \"Save with File Rescue\".")
            .setPositiveButton("Get Shizuku", (d, w) -> openShizuku())
            .setNegativeButton("Cancel", null)
            .show();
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
        if (req == REQ_PDF) {
            askPdfPassword(Saver.displayName(this, u), () -> getContentResolver().openInputStream(u));
            return;
        }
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
        } else if (req == REQ_UNLOCK && source != null && source.pkg != null) {
            String old = hiddenTree();
            if (old != null && !old.equals(u.toString())) {
                try {
                    getContentResolver().releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) { }
            }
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
        if (chipPdf.isChecked()) t.add(Saver.PDF);
        if (chipVideo.isChecked()) t.add(Saver.VIDEO);
        if (chipAudio.isChecked()) t.add(Saver.AUDIO);
        if (chipImage.isChecked()) t.add(Saver.IMAGE);
        if (chipDoc.isChecked()) t.add(Saver.DOC);
        if (chipAll.isChecked()) t.add(ALL);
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
        if (types.isEmpty()) { Toast.makeText(this, "Pick at least one file type", Toast.LENGTH_SHORT).show(); return; }
        busy = true;
        checkedCount = 0;
        final Source s = source;
        progressScan.setVisibility(View.VISIBLE);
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
            List<Item> grouped = groupVideoPieces(found);
            found.clear();
            found.addAll(grouped);
            Collections.sort(found, (x, y) -> Long.compare(y.modified, x.modified));
            final boolean bl = blocked;
            runOnUiThread(() -> {
                busy = false;
                scanned = true;
                progressScan.setVisibility(View.GONE);
                items.clear();
                items.addAll(found);
                note = bl ? "\nSome files are in a hidden folder — tap \"Unlock hidden\"." : "";
                if (!bl && checkedCount == 0 && s.pkg != null)
                    note = "\nNo files were readable in this app's folders. It may keep downloads in private storage that only a rooted phone can open.";
                else if (!bl && found.isEmpty() && !types.contains(ALL))
                    note = "\nTry the \"All files\" chip: some apps save files without .pdf/.mp4 at the end.";
                btnUnlock.setText(bl ? "Unlock hidden" : "Hidden folder");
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
            else add(f.getName(), f.length(), f.lastModified(), dir.getName(), f, null, app, types, out, seen,
                () -> new FileInputStream(f));
        }
    }

    private void walkDoc(DocumentFile dir, String app, Set<String> types, List<Item> out, Set<String> seen, int depth) {
        if (depth > 15) return;
        for (DocumentFile f : dir.listFiles()) {
            if (f.isDirectory()) walkDoc(f, app, types, out, seen, depth + 1);
            else if (f.getName() != null)
                add(f.getName(), f.length(), f.lastModified(), dir.getName(), null, f.getUri(), app, types, out, seen,
                    () -> getContentResolver().openInputStream(f.getUri()));
        }
    }

    private void shellWalk(String dir, String app, Set<String> types, List<Item> out, Set<String> seen) {
        for (String[] f : Shell.listFiles(dir)) {
            try {
                File path = new File(f[2]);
                final String full = f[2];
                Item it = add(path.getName(), Long.parseLong(f[0]), Long.parseLong(f[1]) * 1000,
                    path.getParentFile() == null ? "" : path.getParentFile().getName(), null, null, app, types, out, seen,
                    () -> Shell.open(full));
                if (it != null) it.shellPath = f[2];
            } catch (NumberFormatException ignored) { }
        }
    }

    private Item add(String name, long size, long modified, String folder, File file, Uri uri,
                     String app, Set<String> types, List<Item> out, Set<String> seen, Opener opener) {
        checkedCount++;
        if (size <= 0) return null;
        boolean all = types.contains(ALL);
        String type = Saver.typeOf(name);
        String fixed = null, hint = null;
        if (type == null) {
            // No known extension: with "All files" on, look inside the file to find out what it is.
            if (!all || size < 10 * 1024) return null;
            String e = null;
            try { e = Saver.sniff(opener.open()); } catch (Exception ignored) { }
            if (e != null) {
                fixed = name + "." + e;
                type = Saver.typeOf(fixed);
                hint = "No extension · detected as " + e.toUpperCase(Locale.ROOT) + " from its contents";
            } else {
                type = Saver.OTHER;
                hint = "Unknown type · may be encrypted by the app";
            }
        } else if (!all && !types.contains(type)) {
            return null;
        }
        if (!seen.add(name + "|" + size)) return null;   // same file found in two places
        String meta = Formatter.formatShortFileSize(this, size) + "  ·  "
            + DateUtils.formatDateTime(this, modified, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH)
            + "  ·  " + folder;
        Item it = new Item(name, type, meta, app, size, modified, file, uri);
        it.saveName = fixed;
        it.autoName = fixed;
        it.hint = hint;
        it.opener = opener;
        out.add(it);
        return it;
    }

    // ---------- streaming videos (hundreds of .ts pieces) ----------

    /** Replaces the .ts pieces of each streamed video with one row that joins them when saved. */
    private List<Item> groupVideoPieces(List<Item> found) {
        java.util.Map<String, List<Item>> groups = new java.util.LinkedHashMap<>();
        for (Item it : found) {
            if (!Saver.ext(it.name).equals("ts")) continue;
            String dir = it.file != null ? it.file.getParent()
                : it.shellPath != null ? new File(it.shellPath).getParent() : null;
            if (dir == null) continue;
            String key = dir + "|" + it.name.replaceAll("\\d+\\.ts$", "");
            List<Item> l = groups.get(key);
            if (l == null) { l = new ArrayList<>(); groups.put(key, l); }
            l.add(it);
        }
        List<Item> out = new ArrayList<>(found);
        Set<String> usedNames = new HashSet<>();
        for (java.util.Map.Entry<String, List<Item>> e : groups.entrySet()) {
            List<Item> parts = e.getValue();
            if (parts.size() < 3) continue;
            Collections.sort(parts, (a, b) -> comparePieceNumbers(a.name, b.name));
            out.removeAll(new HashSet<>(parts));
            long size = 0, mod = 0;
            for (Item p : parts) { size += p.size; mod = Math.max(mod, p.modified); }
            String folder = new File(e.getKey().substring(0, e.getKey().indexOf('|'))).getName();
            String name = "Video " + folder + ".ts";
            for (int n = 2; !usedNames.add(name); n++) name = "Video " + folder + " (" + n + ").ts";
            Item first = parts.get(0);
            String meta = parts.size() + " pieces  ·  " + Formatter.formatShortFileSize(this, size) + "  ·  "
                + DateUtils.formatDateTime(this, mod, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH);
            Item v = new Item(name, Saver.VIDEO, meta, first.app, size, mod, null, null);
            v.parts = parts;
            v.locked = !isPlainVideoPiece(first);
            v.hint = v.locked
                ? "🔒 Encrypted by the app · plays only inside it, can't be saved"
                : "✓ One lecture · pieces are joined into one video when saved";
            v.opener = () -> joinPieces(parts);
            out.add(v);
        }
        return out;
    }

    /** Orders "…8499.ts" before "…8500.ts" (compares the trailing numbers, however long). */
    private static int comparePieceNumbers(String a, String b) {
        String x = a.replaceAll("^.*?(\\d+)\\.ts$", "$1"), y = b.replaceAll("^.*?(\\d+)\\.ts$", "$1");
        if (x.length() != y.length()) return x.length() - y.length();
        int c = x.compareTo(y);
        return c != 0 ? c : a.compareTo(b);
    }

    /** A normal (unencrypted) video piece starts with the MPEG-TS sync byte 0x47 every 188 bytes. */
    private static boolean isPlainVideoPiece(Item piece) {
        byte[] b = new byte[189];
        int n = 0;
        try (InputStream in = piece.opener.open()) {
            int r;
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
        } catch (Exception e) {
            return false;
        }
        return n > 0 && b[0] == 0x47 && (n < 189 || b[188] == 0x47);
    }

    private static InputStream joinPieces(List<Item> parts) {
        return new java.io.SequenceInputStream(new java.util.Enumeration<InputStream>() {
            int i = 0;
            public boolean hasMoreElements() { return i < parts.size(); }
            public InputStream nextElement() {
                try {
                    return parts.get(i++).opener.open();
                } catch (Exception e) {
                    throw new RuntimeException("Couldn't read piece " + i, e);
                }
            }
        });
    }

    // ---------- list & selection ----------

    private void refreshList() {
        String q = etSearch.getText() == null ? "" : etSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
        shown.clear();
        for (Item it : items)
            if (q.isEmpty() || it.displayName().toLowerCase(Locale.ROOT).contains(q)
                || it.name.toLowerCase(Locale.ROOT).contains(q)) shown.add(it);
        adapter.notifyDataSetChanged();
        emptyView.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        if (source == null) tvEmpty.setText("Choose an app above, then tap Scan.\n\nTip: in any app you can also tap Share → \"Save with File Rescue\".");
        else if (!scanned) tvEmpty.setText("Tap Scan to look for files.");
        else if (items.isEmpty()) tvEmpty.setText("No matching files found in " + source.name + "." + note);
        else tvEmpty.setText("Nothing matches your search.");
        showCount();
    }

    private void showCount() {
        int sel = 0;
        for (Item it : items) if (it.checked) sel++;
        if (scanned) {
            tvStatus.setText("Found " + items.size() + " of " + checkedCount + " files checked"
                + (shown.size() != items.size() ? " · " + shown.size() + " match" : "")
                + (sel > 0 ? " · " + sel + " selected" : " · tap to select, hold to open") + note);
        } else {
            tvStatus.setText("");
        }
        if (busy && progressSave.getVisibility() == View.VISIBLE) return;
        if (sel > 0) {
            fab.setText("Save " + sel + (sel == 1 ? " file" : " files"));
            fab.show();
        } else {
            fab.hide();
        }
        boolean all = !shown.isEmpty();
        for (Item it : shown) all &= it.checked;
        btnAll.setText(all ? "Clear" : "Select all");
        btnAll.setVisibility(shown.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void toggleAll() {
        boolean all = !shown.isEmpty();
        for (Item it : shown) all &= it.checked;
        for (Item it : shown) it.checked = !all;
        adapter.notifyDataSetChanged();
        showCount();
    }

    private static String badgeText(String type) {
        switch (type) {
            case Saver.PDF: return "PDF";
            case Saver.VIDEO: return "VIDEO";
            case Saver.AUDIO: return "AUDIO";
            case Saver.IMAGE: return "IMG";
            case Saver.OTHER: return "?";
            default: return "DOC";
        }
    }

    private static int badgeColor(String type) {
        switch (type) {
            case Saver.PDF: return 0xFFE53935;
            case Saver.VIDEO: return 0xFF8E24AA;
            case Saver.AUDIO: return 0xFFF57C00;
            case Saver.IMAGE: return 0xFF43A047;
            case Saver.OTHER: return 0xFF757575;
            default: return 0xFF1E88E5;
        }
    }

    private final class FileAdapter extends RecyclerView.Adapter<FileAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final TextView badge, name, meta, renamed;
            final CheckBox check;
            final View more;

            VH(View v) {
                super(v);
                badge = v.findViewById(R.id.badge);
                name = v.findViewById(R.id.tvName);
                meta = v.findViewById(R.id.tvMeta);
                renamed = v.findViewById(R.id.tvRenamed);
                check = v.findViewById(R.id.check);
                more = v.findViewById(R.id.btnMore);
                v.setOnClickListener(x -> {
                    Item it = at();
                    if (it == null) return;
                    it.checked = !it.checked;
                    notifyItemChanged(getBindingAdapterPosition());
                    showCount();
                });
                v.setOnLongClickListener(x -> {
                    Item it = at();
                    if (it != null) openItem(it);
                    return true;
                });
                badge.setOnClickListener(x -> { Item it = at(); if (it != null) openItem(it); });
                more.setOnClickListener(x -> { Item it = at(); if (it != null) showItemMenu(x, it); });
            }

            Item at() {
                int p = getBindingAdapterPosition();
                return p < 0 || p >= shown.size() ? null : shown.get(p);
            }
        }

        @NonNull @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_file, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            Item it = shown.get(pos);
            h.name.setText(it.displayName());
            h.meta.setText(it.meta);
            String extra = it.saveName != null && !it.saveName.equals(it.autoName) ? "Renamed · was " + it.name : it.hint;
            if (extra != null) {
                h.renamed.setVisibility(View.VISIBLE);
                h.renamed.setText(extra);
            } else {
                h.renamed.setVisibility(View.GONE);
            }
            h.badge.setText(badgeText(it.type));
            h.badge.setBackgroundTintList(ColorStateList.valueOf(badgeColor(it.type)));
            h.check.setChecked(it.checked);
            h.itemView.setBackgroundColor(it.checked
                ? MaterialColors.getColor(h.itemView, com.google.android.material.R.attr.colorSecondaryContainer)
                : Color.TRANSPARENT);
        }

        @Override
        public int getItemCount() { return shown.size(); }
    }

    private void showItemMenu(View anchor, Item it) {
        PopupMenu pm = new PopupMenu(this, anchor);
        pm.getMenu().add(0, 1, 0, "Open / preview");
        pm.getMenu().add(0, 2, 1, "Rename before saving");
        pm.getMenu().add(0, 3, 2, "Save just this file");
        if (Saver.PDF.equals(it.type)) pm.getMenu().add(0, 4, 3, "Remove password (you know it)");
        pm.setOnMenuItemClickListener(m -> {
            if (m.getItemId() == 1) openItem(it);
            else if (m.getItemId() == 2) rename(it);
            else if (m.getItemId() == 4) askPdfPassword(it.displayName(), it.opener);
            else saveItems(Collections.singletonList(it));
            return true;
        });
        pm.show();
    }

    // ---------- preview ----------

    private void openItem(Item it) {
        if (it.file != null) {
            launchViewer(FileProvider.getUriForFile(this, getPackageName() + ".files", it.file), it.displayName());
        } else if (it.locked) {
            Toast.makeText(this, "This video is encrypted by the app and only plays inside it", Toast.LENGTH_LONG).show();
        } else if (it.uri != null) {
            launchViewer(it.uri, it.displayName());
        } else {
            // Shizuku files and joined videos can't be handed to other apps directly, so copy a preview first.
            Toast.makeText(this, it.parts != null ? "Joining video for preview…" : "Preparing preview…", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                try {
                    File dir = new File(getCacheDir(), "preview");
                    File[] old = dir.listFiles();
                    if (old != null) for (File f : old) f.delete();
                    dir.mkdirs();
                    File copy = new File(dir, it.displayName());
                    try (InputStream in = it.opener.open(); OutputStream out = new FileOutputStream(copy)) {
                        byte[] buf = new byte[64 * 1024];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    }
                    Uri u = FileProvider.getUriForFile(this, getPackageName() + ".files", copy);
                    runOnUiThread(() -> launchViewer(u, it.displayName()));
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, "Couldn't open: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        }
    }

    private void launchViewer(Uri uri, String name) {
        Intent i = new Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, Saver.mime(name))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No app on your phone can open this file type", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Couldn't open: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    // ---------- rename ----------

    private void rename(Item it) {
        View v = getLayoutInflater().inflate(R.layout.dialog_rename, null);
        TextInputEditText et = v.findViewById(R.id.etName);
        String cur = it.displayName();
        et.setText(cur);
        int dot = cur.lastIndexOf('.');
        et.setSelection(0, dot > 0 ? dot : cur.length());
        AlertDialog dlg = new MaterialAlertDialogBuilder(this)
            .setTitle("Rename before saving")
            .setView(v)
            .setPositiveButton("OK", (d, w) -> {
                String n = Saver.cleanName(et.getText() == null ? "" : et.getText().toString(), cur);
                if (n == null) return;
                it.saveName = n.equals(it.name) ? null : n;
                it.checked = true;
                refreshList();
            })
            .setNeutralButton("Original name", (d, w) -> { it.saveName = it.autoName; refreshList(); })
            .setNegativeButton("Cancel", null)
            .create();
        if (dlg.getWindow() != null)
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        dlg.show();
        et.requestFocus();
    }

    // ---------- remove a PDF password you know ----------

    private void pickPdfToUnlock() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/pdf");
        startActivityForResult(i, REQ_PDF);
    }

    private void askPdfPassword(String name, Opener src) {
        String dest = prefs.getString("dest", null);
        if (dest == null) {
            Toast.makeText(this, "Choose the folder to save into first", Toast.LENGTH_LONG).show();
            pickDest();
            return;
        }
        View v = getLayoutInflater().inflate(R.layout.dialog_password, null);
        TextInputEditText et = v.findViewById(R.id.etPassword);
        AlertDialog dlg = new MaterialAlertDialogBuilder(this)
            .setTitle("Remove password")
            .setMessage(name + "\n\nType the password you use to open this PDF. An unlocked copy is saved to "
                + "Unlocked/PDFs in your save folder; the original is not changed.")
            .setView(v)
            .setPositiveButton("Unlock", (d, w) -> {
                String pw = et.getText() == null ? "" : et.getText().toString();
                if (!pw.isEmpty()) unlockPdf(name, src, pw, dest);
            })
            .setNegativeButton("Cancel", null)
            .create();
        if (dlg.getWindow() != null)
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        dlg.show();
        et.requestFocus();
    }

    private void unlockPdf(String name, Opener src, String password, String dest) {
        progressScan.setVisibility(View.VISIBLE);
        tvStatus.setText("Unlocking " + name + "…");
        new Thread(() -> {
            String error;
            String outName = name.replaceAll("(?i)\\.pdf$", "") + " (unlocked).pdf";
            File tmp = new File(getCacheDir(), "unlock.pdf");
            try {
                error = PdfUnlock.unlock(this, src, password, tmp);
                if (error == null && !Saver.save(this, Uri.parse(dest), "Unlocked", outName, new FileInputStream(tmp)))
                    error = "An unlocked copy named \"" + outName + "\" is already in Unlocked/PDFs.";
            } catch (Throwable e) {
                error = "Couldn't unlock this PDF: " + e.getMessage();
            } finally {
                tmp.delete();
            }
            final String err = error;
            runOnUiThread(() -> {
                progressScan.setVisibility(View.GONE);
                showCount();
                if (err == null) {
                    Snackbar.make(findViewById(R.id.root), "Saved " + outName + " to Unlocked/PDFs", Snackbar.LENGTH_LONG).show();
                } else {
                    MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(this)
                        .setTitle("Not unlocked").setMessage(err).setNegativeButton("Close", null);
                    if (err.startsWith("Wrong password"))
                        b.setPositiveButton("Try again", (d, w) -> askPdfPassword(name, src));
                    b.show();
                }
            });
        }).start();
    }

    // ---------- saving ----------

    private void saveItems(List<Item> sel) {
        String dest = prefs.getString("dest", null);
        if (dest == null) {
            Toast.makeText(this, "Choose the folder to save into first", Toast.LENGTH_LONG).show();
            pickDest();
            return;
        }
        if (sel.isEmpty()) { Toast.makeText(this, "Tap the files you want first", Toast.LENGTH_SHORT).show(); return; }
        if (busy) return;
        busy = true;
        fab.hide();
        progressSave.setMax(sel.size());
        progressSave.setProgressCompat(0, false);
        progressSave.setVisibility(View.VISIBLE);
        new Thread(() -> {
            int ok = 0, skip = 0, fail = 0, locked = 0;
            for (int i = 0; i < sel.size(); i++) {
                Item it = sel.get(i);
                final int done = i;
                runOnUiThread(() -> {
                    progressSave.setProgressCompat(done, true);
                    tvStatus.setText("Saving " + (done + 1) + " of " + sel.size() + ": " + it.displayName());
                });
                if (it.locked) { locked++; continue; }
                try {
                    InputStream in = it.opener.open();
                    if (Saver.save(this, Uri.parse(dest), it.app, it.displayName(), in)) ok++;
                    else skip++;
                } catch (Exception e) {
                    fail++;
                }
            }
            final String msg = "Saved " + ok + (ok == 1 ? " file" : " files")
                + (skip > 0 ? " · " + skip + " already there" : "")
                + (fail > 0 ? " · " + fail + " failed" : "")
                + (locked > 0 ? " · " + locked + " encrypted (can't be saved)" : "");
            final boolean failed = fail > 0;
            runOnUiThread(() -> {
                busy = false;
                progressSave.setVisibility(View.GONE);
                for (Item it : sel) it.checked = false;
                refreshList();
                if (failed) {
                    new MaterialAlertDialogBuilder(this).setTitle("Some files failed")
                        .setMessage(msg + "\n\nTry choosing the save folder again.")
                        .setPositiveButton("OK", null).show();
                } else {
                    Snackbar.make(findViewById(R.id.root), msg, Snackbar.LENGTH_LONG).show();
                }
            });
        }).start();
    }

    private void showHelp() {
        new MaterialAlertDialogBuilder(this)
            .setTitle("How it works")
            .setMessage("1. Pick the app that has your files.\n"
                + "2. Pick the folder to save into. Files go into <folder>/<App>/<Type>/.\n"
                + "3. Scan, tap files to select them, then tap Save.\n\n"
                + "• Hold a file (or tap its colored badge) to open it.\n"
                + "• ⋮ on a file → Rename before saving, or save just that one.\n"
                + "• Hidden folder → choose, reselect or forget an app's hidden Android/data folder, or use Shizuku.\n"
                + "• ⋮ → Remove PDF password: save an unlocked copy of a PDF whose password you know.\n"
                + "• In any app: Share → \"Save with File Rescue\" saves the file directly.")
            .setPositiveButton("Got it", null)
            .show();
    }
}
