package com.arpanjot.filerescue;

import android.content.pm.PackageManager;

import java.io.BufferedReader;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import rikka.shizuku.Shizuku;

/** Runs commands through Shizuku, which has the access needed to read other apps' Android/data folders. */
final class Shell {

    static final String SHIZUKU_PKG = "moe.shizuku.privileged.api";

    static boolean running() {
        try {
            return Shizuku.pingBinder() && !Shizuku.isPreV11();
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean allowed() {
        try {
            return running() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private static Process exec(String... cmd) throws Exception {
        // newProcess is not public in the Shizuku API, but it is the simplest way to stream a file out.
        Method m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
        m.setAccessible(true);
        return (Process) m.invoke(null, cmd, null, null);
    }

    /** Every file under dir as {size, modifiedSeconds, path}. */
    static List<String[]> listFiles(String dir) {
        List<String[]> out = new ArrayList<>();
        try {
            Process p = exec("find", dir, "-type", "f", "-exec", "stat", "-c", "%s|%Y|%n", "{}", "+");
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"))) {
                String line;
                while ((line = r.readLine()) != null) {
                    String[] parts = line.split("[|]", 3);
                    if (parts.length == 3) out.add(parts);
                }
            }
            p.waitFor();
        } catch (Exception ignored) { }
        return out;
    }

    static InputStream open(String path) throws IOException {
        try {
            final Process p = exec("cat", path);
            return new FilterInputStream(p.getInputStream()) {
                @Override public void close() throws IOException {
                    try { super.close(); } finally { p.destroy(); }
                }
            };
        } catch (Exception e) {
            throw new IOException("Shizuku could not read " + path, e);
        }
    }
}
