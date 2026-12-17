package com.emvenhance.core.util;

import android.util.Log;
import androidx.annotation.Nullable;

/**
 * The one log of the EasyLink replacement, under the tag {@value #TAG}, for the whole path of a
 * card payment: SDK set-up, the host app's requests, card search, every EMV stage, the PIN, the
 * card data handed to the host app, its answer, and the end.
 *
 * <p>On in release builds too (the AAR the host app links is a release build), so it never
 * carries card secrets: the PAN only masked ({@link #pan}), track data and field 55 only as
 * lengths ({@link #len}), never a PIN block or a key. Filter with
 * {@code adb logcat -s EASY_REPLACEMENT}.
 *
 * <p>Each line is {@code [step] [source] message}; the step numbers follow the payment from 0
 * (set-up) to 9 (end), the source is SDK, CORE or PAX.
 */
public final class EasyLog {

    public static final String TAG = "EASY_REPLACEMENT";

    private static volatile boolean enabled = true;

    private EasyLog() {
    }

    /** Turns every line off (or back on), e.g. from a host app setting. On by default. */
    public static void setEnabled(boolean on) {
        enabled = on;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static void d(String step, String source, String message) {
        if (enabled) {
            Log.d(TAG, line(step, source, message));
        }
    }

    public static void i(String step, String source, String message) {
        if (enabled) {
            Log.i(TAG, line(step, source, message));
        }
    }

    public static void w(String step, String source, String message) {
        if (enabled) {
            Log.w(TAG, line(step, source, message));
        }
    }

    public static void e(String step, String source, String message, @Nullable Throwable error) {
        if (enabled) {
            Log.e(TAG, line(step, source, message), error);
        }
    }

    private static String line(String step, String source, String message) {
        return "[" + step + "] [" + source + "] " + message;
    }

    /** The PAN masked: first 6 and last 4 digits, e.g. 512345******1234. */
    public static String pan(@Nullable String pan) {
        if (pan == null || pan.isEmpty()) {
            return "-";
        }
        String digits = pan.trim();
        if (digits.length() <= 10) {
            return "****" + digits.substring(Math.max(0, digits.length() - 4));
        }
        StringBuilder sb = new StringBuilder(digits.substring(0, 6));
        for (int i = 6; i < digits.length() - 4; i++) {
            sb.append('*');
        }
        return sb.append(digits.substring(digits.length() - 4)).toString();
    }

    /** A secret's size only: "142B" for 284 hex chars, "-" when absent. */
    public static String len(@Nullable String hex) {
        return hex == null || hex.isEmpty() ? "-" : (hex.length() / 2) + "B";
    }

    /**
     * A secret (service account, SACS, challenge, key) without its value: the first 3
     * characters, '*' for the rest, the length and a short SHA-256 fingerprint, e.g.
     * "mkn******** (11 chars, sha256:1a2b3c4d)". The fingerprint shows whether two steps hold
     * the same value (saved / read / decrypted) without revealing any of it.
     */
    public static String secret(@Nullable String value) {
        if (value == null) {
            return "null";
        }
        if (value.isEmpty()) {
            return "empty";
        }
        int shown = value.length() > 6 ? 3 : 0;
        StringBuilder masked = new StringBuilder(value.substring(0, shown));
        for (int i = shown; i < value.length(); i++) {
            masked.append('*');
        }
        return masked + " (" + value.length() + " chars, sha256:" + fingerprint(value) + ")";
    }

    private static String fingerprint(String value) {
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                hex.append(String.format(java.util.Locale.US, "%02x", hash[i]));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            return "?";
        }
    }

    /** Whether a value is there, without showing it. */
    public static String has(@Nullable String value) {
        return value == null || value.isEmpty() ? "no" : "yes";
    }
}
