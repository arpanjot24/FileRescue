package com.arpanjot.filerescue;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.color.DynamicColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;

import java.util.ArrayList;
import java.util.List;

/**
 * Works for any app on any Android version: open the file there, tap Share → "Save with File Rescue".
 * One file: you can rename it first. Several files: they are saved straight away.
 */
public class ShareActivity extends AppCompatActivity {

    private String dest, app;
    private boolean saving;

    @Override
    protected void onCreate(Bundle b) {
        DynamicColors.applyToActivityIfAvailable(this);
        super.onCreate(b);
        dest = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE).getString("dest", null);
        if (dest == null) {
            Toast.makeText(this, "Open File Rescue and choose a save folder first", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        Intent in = getIntent();
        List<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(in.getAction())) {
            Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        } else {
            ArrayList<Uri> l = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (l != null) uris.addAll(l);
        }
        if (uris.isEmpty()) {
            Toast.makeText(this, "Nothing to save (share a file, not a link)", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        app = "Shared";
        Uri ref = getReferrer();
        if (ref != null && "android-app".equals(ref.getScheme())) {
            try {
                PackageManager pm = getPackageManager();
                app = pm.getApplicationLabel(pm.getApplicationInfo(ref.getHost(), 0)).toString();
            } catch (Exception ignored) { }
        }

        List<String> names = new ArrayList<>();
        for (Uri u : uris) names.add(nameOf(u));
        if (uris.size() == 1) askName(uris, names);
        else save(uris, names);
    }

    private void askName(List<Uri> uris, List<String> names) {
        String original = names.get(0);
        View v = getLayoutInflater().inflate(R.layout.dialog_rename, null);
        TextInputEditText et = v.findViewById(R.id.etName);
        et.setText(original);
        int dot = original.lastIndexOf('.');
        et.setSelection(0, dot > 0 ? dot : original.length());
        AlertDialog dlg = new MaterialAlertDialogBuilder(this)
            .setTitle("Save from " + app)
            .setView(v)
            .setPositiveButton("Save", (d, w) -> {
                String n = Saver.cleanName(et.getText() == null ? "" : et.getText().toString(), original);
                names.set(0, n == null ? original : n);
                save(uris, names);
            })
            .setNegativeButton("Cancel", null)
            .setOnDismissListener(d -> { if (!saving) finish(); })
            .create();
        if (dlg.getWindow() != null)
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        dlg.show();
        et.requestFocus();
    }

    private void save(List<Uri> uris, List<String> names) {
        saving = true;
        Toast.makeText(this, "Saving " + uris.size() + (uris.size() == 1 ? " file…" : " files…"), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            int ok = 0, skip = 0, fail = 0;
            for (int i = 0; i < uris.size(); i++) {
                try {
                    if (Saver.save(this, Uri.parse(dest), app, names.get(i), getContentResolver().openInputStream(uris.get(i)))) ok++;
                    else skip++;
                } catch (Exception e) {
                    fail++;
                }
            }
            String msg = "Saved " + ok + " to " + app + (skip > 0 ? ", " + skip + " already there" : "")
                + (fail > 0 ? ", " + fail + " failed" : "");
            runOnUiThread(() -> {
                Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_LONG).show();
                finish();
            });
        }).start();
    }

    private String nameOf(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (Exception ignored) { }
        String s = u.getLastPathSegment();
        return s == null ? "file_" + System.currentTimeMillis() : s.replaceAll(".*/", "");
    }
}
