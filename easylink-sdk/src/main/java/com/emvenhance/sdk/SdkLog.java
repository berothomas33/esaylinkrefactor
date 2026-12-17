package com.emvenhance.sdk;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.util.EasyLog;

/**
 * The SDK's lines in the one log of the EasyLink replacement ({@link EasyLog}, tag
 * {@value EasyLog#TAG}), with source "SDK". Each call names its step of the payment.
 */
public final class SdkLog {

    /** The log's tag, for a logcat filter. */
    public static final String TAG = EasyLog.TAG;

    private static final String SOURCE = "SDK";

    private SdkLog() {
    }

    /** Turns the whole log off (or back on). On by default. */
    public static void setEnabled(boolean enabled) {
        EasyLog.setEnabled(enabled);
    }

    public static boolean isEnabled() {
        return EasyLog.isEnabled();
    }

    public static void d(@NonNull String step, @NonNull String message) {
        EasyLog.d(step, SOURCE, message);
    }

    public static void i(@NonNull String step, @NonNull String message) {
        EasyLog.i(step, SOURCE, message);
    }

    public static void w(@NonNull String step, @NonNull String message) {
        EasyLog.w(step, SOURCE, message);
    }

    public static void e(@NonNull String step, @NonNull String message,
            @Nullable Throwable throwable) {
        EasyLog.e(step, SOURCE, message, throwable);
    }

    /**
     * Who called into the SDK: the first frame outside this SDK, e.g.
     * {@code PaxUtils.saleTransaction:458}, so the log shows which host app screen asked.
     */
    @NonNull
    static String caller() {
        StackTraceElement[] stack = Thread.currentThread().getStackTrace();
        for (StackTraceElement frame : stack) {
            String cls = frame.getClassName();
            if (cls.startsWith("com.emvenhance.") || cls.startsWith("java.")
                    || cls.startsWith("dalvik.") || cls.startsWith("android.os.")) {
                continue;
            }
            String simple = cls.substring(cls.lastIndexOf('.') + 1);
            return simple + "." + frame.getMethodName() + ":" + frame.getLineNumber()
                    + " on " + Thread.currentThread().getName();
        }
        return "unknown on " + Thread.currentThread().getName();
    }
}
