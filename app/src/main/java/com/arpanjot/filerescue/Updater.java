package com.arpanjot.filerescue;

import android.app.Activity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Checks the latest GitHub release; if its number is higher than this build, downloads and installs it. */
final class Updater {

    static void check(Activity a, boolean manual) {
        if (manual) toast(a, "Checking for updates…");
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(
                    "https://api.github.com/repos/" + BuildConfig.UPDATE_REPO + "/releases/latest").openConnection();
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setConnectTimeout(15000);
                c.setReadTimeout(15000);
                if (c.getResponseCode() != 200) {
                    if (manual) toast(a, "No update published yet");
                    return;
                }
                JSONObject j = new JSONObject(readAll(c.getInputStream()));
                int latest = Integer.parseInt(j.getString("tag_name").replaceAll("\\D", ""));
                String apk = null;
                JSONArray assets = j.getJSONArray("assets");
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject as = assets.getJSONObject(i);
                    if (as.getString("name").endsWith(".apk")) apk = as.getString("browser_download_url");
                }
                if (latest <= BuildConfig.VERSION_CODE || apk == null) {
                    if (manual) toast(a, "You have the latest version (v" + BuildConfig.VERSION_NAME + ")");
                    return;
                }
                final String url = apk;
                final String notes = j.optString("body", "");
                a.runOnUiThread(() -> {
                    if (a.isFinishing()) return;
                    new MaterialAlertDialogBuilder(a)
                        .setTitle("Update available: v1." + latest)
                        .setMessage(notes.isEmpty() ? "A new version is ready." : notes)
                        .setPositiveButton("Update now", (d, w) -> download(a, url))
                        .setNegativeButton("Later", null)
                        .show();
                });
            } catch (Exception e) {
                if (manual) toast(a, "Update check failed: " + e.getMessage());
            }
        }).start();
    }

    private static void download(Activity a, String url) {
        if (!a.getPackageManager().canRequestPackageInstalls()) {
            toast(a, "Allow File Rescue to install updates, then tap Update again");
            a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + a.getPackageName())));
            return;
        }
        toast(a, "Downloading update…");
        new Thread(() -> {
            try {
                File dir = new File(a.getCacheDir(), "updates");
                dir.mkdirs();
                File apk = new File(dir, "update.apk");
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(apk)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".files", apk);
                Intent i = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                a.startActivity(i);
            } catch (Exception e) {
                toast(a, "Download failed: " + e.getMessage());
            }
        }).start();
    }

    private static String readAll(InputStream in) throws java.io.IOException {
        try (InputStream s = in) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = s.read(buf)) > 0) b.write(buf, 0, n);
            return b.toString("UTF-8");
        }
    }

    private static void toast(Activity a, String msg) {
        a.runOnUiThread(() -> Toast.makeText(a, msg, Toast.LENGTH_LONG).show());
    }
}
