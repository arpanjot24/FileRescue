package com.arpanjot.filerescue;

import android.net.Uri;

/** An app (or folder) to pull files out of. Paths are relative to internal storage. */
final class Source {
    final String name;
    final String pkg;
    final Uri tree;
    final String[] paths;

    Source(String name, String pkg, Uri tree, String... paths) {
        this.name = name;
        this.pkg = pkg;
        this.tree = tree;
        this.paths = paths;
    }

    static Source generic(String label, String pkg) {
        return new Source(label, pkg, null, "Android/media/" + pkg, "Android/data/" + pkg);
    }

    static Source custom(String name, Uri tree) {
        return new Source(name, null, tree);
    }

    static final Source[] KNOWN = {
        new Source("Telegram", "org.telegram.messenger", null,
            "Telegram", "Download/Telegram", "Movies/Telegram", "Pictures/Telegram",
            "Android/media/org.telegram.messenger", "Android/data/org.telegram.messenger"),
        new Source("Telegram X", "org.thunderdog.challegram", null,
            "Download/Telegram X", "Android/media/org.thunderdog.challegram",
            "Android/data/org.thunderdog.challegram"),
        new Source("WhatsApp", "com.whatsapp", null,
            "WhatsApp/Media", "Android/media/com.whatsapp", "Android/data/com.whatsapp"),
        new Source("WhatsApp Business", "com.whatsapp.w4b", null,
            "WhatsApp Business/Media", "Android/media/com.whatsapp.w4b", "Android/data/com.whatsapp.w4b"),
        new Source("Instagram", "com.instagram.android", null,
            "Pictures/Instagram", "Movies/Instagram", "Android/media/com.instagram.android",
            "Android/data/com.instagram.android"),
        new Source("Messenger", "com.facebook.orca", null,
            "Pictures/Messenger", "Movies/Messenger", "Android/data/com.facebook.orca"),
        new Source("Downloads folder", null, null, "Download"),
    };
}
