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
    static final String PDF = "PDFs", VIDEO = "Videos", AUDIO = "Audio", IMAGE = "Images", DOC = "Documents", OTHER = "Other";

    /**
     * Guesses a file's real type from its first bytes, for apps that save downloads without an extension.
     * Returns an extension like "pdf", or null if unknown (often an encrypted file).
     */
    static String sniff(InputStream in) {
        byte[] b = new byte[12];
        int n = 0;
        try (InputStream s = in) {
            int r;
            while (n < b.length && (r = s.read(b, n, b.length - n)) > 0) n += r;
        } catch (Exception e) {
            return null;
        }
        if (n >= 4 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F') return "pdf";
        if (n >= 8 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') return "mp4";
        if (n >= 4 && (b[0] & 0xff) == 0x1A && (b[1] & 0xff) == 0x45 && (b[2] & 0xff) == 0xDF && (b[3] & 0xff) == 0xA3) return "mkv";
        if (n >= 3 && b[0] == 'I' && b[1] == 'D' && b[2] == '3') return "mp3";
        if (n >= 4 && b[0] == 'O' && b[1] == 'g' && b[2] == 'g' && b[3] == 'S') return "ogg";
        if (n >= 3 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xD8 && (b[2] & 0xff) == 0xFF) return "jpg";
        if (n >= 4 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "png";
        if (n >= 4 && b[0] == 'P' && b[1] == 'K' && b[2] == 3 && b[3] == 4) return "zip";
        return null;
    }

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

    /** The file name an app gives for a shared or picked file. */
    static String displayName(Context c, Uri u) {
        try (android.database.Cursor cur = c.getContentResolver().query(u,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst() && cur.getString(0) != null) return cur.getString(0);
        } catch (Exception ignored) { }
        String s = u.getLastPathSegment();
        return s == null ? "file_" + System.currentTimeMillis() : s.replaceAll(".*/", "");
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
