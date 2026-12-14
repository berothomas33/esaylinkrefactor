package com.emvenhance.sdk;

import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Shared logger for both the {@code :sdk-aidl} client and server AIDL bridge.
 * Uses the SDK package name ({@value #TAG}) as the single logcat tag so callers only pass messages.
 */
public final class SdkLog {

    public static final String TAG = "com.emvenhance.sdk";

    private static volatile boolean enabled = true;

    private SdkLog() {
    }

    public static void setEnabled(boolean enabled) {
        SdkLog.enabled = enabled;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static void d(@NonNull String message) {
        if (enabled) {
            Log.d(TAG, message);
        }
    }

    public static void i(@NonNull String message) {
        if (enabled) {
            Log.i(TAG, message);
        }
    }

    public static void w(@NonNull String message) {
        if (enabled) {
            Log.w(TAG, message);
        }
    }

    public static void e(@NonNull String message) {
        if (enabled) {
            Log.e(TAG, message);
        }
    }

    public static void e(@NonNull String message, @Nullable Throwable throwable) {
        if (enabled) {
            Log.e(TAG, message, throwable);
        }
    }
}
