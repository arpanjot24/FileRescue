package com.arpanjot.filerescue;

import android.content.Context;

import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException;

import java.io.File;
import java.io.InputStream;

/**
 * Saves a copy of a password-protected PDF without the password, using the password you type.
 * It never guesses: if the password is wrong, nothing is saved.
 */
final class PdfUnlock {

    /** Returns null when the unlocked copy was written to {@code out}, otherwise a message for the user. */
    static String unlock(Context c, MainActivity.Opener src, String password, File out) throws Exception {
        PDFBoxResourceLoader.init(c.getApplicationContext());
        // First check whether the PDF needs a password to open at all.
        try (InputStream in = src.open(); PDDocument d = PDDocument.load(in, "")) {
            return d.isEncrypted()
                ? "This PDF already opens without a password, so there is nothing to remove."
                : "This PDF has no password.";
        } catch (InvalidPasswordException needsPassword) {
            // expected: it is locked with an open password
        }
        try (InputStream in = src.open(); PDDocument d = PDDocument.load(in, password)) {
            d.setAllSecurityToBeRemoved(true);
            d.save(out);
            return null;
        } catch (InvalidPasswordException wrong) {
            return "Wrong password. Nothing was saved.";
        }
    }
}
