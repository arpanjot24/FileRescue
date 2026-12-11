package com.arpanjot.filerescue;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Works for any app on any Android version: open the file there, tap Share → "Save with File Rescue". */
public class ShareActivity extends Activity {

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String dest = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE).getString("dest", null);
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
        String from = "Shared";
        Uri ref = getReferrer();
        if (ref != null && "android-app".equals(ref.getScheme())) {
            try {
                PackageManager pm = getPackageManager();
                from = pm.getApplicationLabel(pm.getApplicationInfo(ref.getHost(), 0)).toString();
            } catch (Exception ignored) { }
        }
        final String app = from;
        Toast.makeText(this, "Saving " + uris.size() + " file(s)…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            int ok = 0, skip = 0, fail = 0;
            for (Uri u : uris) {
                try {
                    if (Saver.save(this, Uri.parse(dest), app, nameOf(u), getContentResolver().openInputStream(u))) ok++;
                    else skip++;
                } catch (Exception e) {
                    fail++;
                }
            }
            String msg = "Saved " + ok + (skip > 0 ? ", " + skip + " already there" : "") + (fail > 0 ? ", " + fail + " failed" : "");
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
