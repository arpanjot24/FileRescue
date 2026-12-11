package com.arpanjot.filerescue;

import android.content.Context;
import android.net.Uri;
import android.webkit.MimeTypeMap;

import androidx.documentfile.provider.DocumentFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** File types and copying into the folder you chose: <folder>/<App>/<Type>/<file>. */
final class Saver {
    static final String PDF = "PDFs", VIDEO = "Videos", AUDIO = "Audio", IMAGE = "Images", DOC = "Documents";

    private static final List<String> VIDEOS = Arrays.asList("mp4", "mkv", "avi", "mov", "webm", "3gp", "m4v", "ts", "flv", "wmv");
    private static final List<String> AUDIOS = Arrays.asList("mp3", "m4a", "ogg", "opus", "wav", "flac", "aac");
    private static final List<String> IMAGES = Arrays.asList("jpg", "jpeg", "png", "webp", "gif", "heic");
    private static final List<String> DOCS = Arrays.asList("doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "epub", "zip", "rar", "7z", "apk");

    static String ext(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    /** null when the file is not one of the kinds we handle. */
    static String typeOf(String name) {
        String e = ext(name);
        if (e.equals("pdf")) return PDF;
        if (VIDEOS.contains(e)) return VIDEO;
        if (AUDIOS.contains(e)) return AUDIO;
        if (IMAGES.contains(e)) return IMAGE;
        if (DOCS.contains(e)) return DOC;
        return null;
    }

    /** Tidies a typed file name and keeps the original extension. null if nothing usable was typed. */
    static String cleanName(String typed, String original) {
        String n = typed.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (n.isEmpty() || n.equals(".")) return null;
        String e = ext(original);
        if (!e.isEmpty() && !ext(n).equals(e)) n = n + "." + e;
        return n;
    }

    static String mime(String name) {
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext(name));
        return m == null ? "application/octet-stream" : m;
    }

    private static DocumentFile dir(DocumentFile parent, String name) throws IOException {
        DocumentFile d = parent.findFile(name);
        if (d != null && d.isDirectory()) return d;
        d = parent.createDirectory(name);
        if (d == null) throw new IOException("Cannot create folder " + name);
        return d;
    }

    /** Copies and closes {@code in}. Returns false if a file with that name is already saved there. */
    static boolean save(Context c, Uri destTree, String app, String name, InputStream in) throws IOException {
        try (InputStream src = in) {
            DocumentFile root = DocumentFile.fromTreeUri(c, destTree);
            if (root == null || !root.canWrite()) throw new IOException("Save folder is not writable — choose it again");
            String type = typeOf(name);
            DocumentFile folder = dir(dir(root, app.replaceAll("[\\\\/:*?\"<>|]", "_")), type == null ? "Other" : type);
            if (folder.findFile(name) != null) return false;
            DocumentFile out = folder.createFile(mime(name), name);
            if (out == null) throw new IOException("Cannot create " + name);
            try (OutputStream dst = c.getContentResolver().openOutputStream(out.getUri())) {
                if (dst == null) throw new IOException("Cannot write " + name);
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = src.read(buf)) > 0) dst.write(buf, 0, n);
            } catch (IOException e) {
                out.delete();
                throw e;
            }
            return true;
        }
    }
}
