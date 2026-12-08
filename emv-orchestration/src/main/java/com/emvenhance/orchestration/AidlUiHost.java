package com.emvenhance.orchestration;

import android.app.Activity;
import androidx.annotation.Nullable;
import java.lang.ref.WeakReference;

/**
 * Process-local bridge between {@link InProcessTerminalClient} and
 * {@link AidlTransactionActivity} so the foreground card-prompt screen reflects live transaction
 * status, handles Cancel, and closes as soon as card interaction finishes.
 */
final class AidlUiHost {

    interface UiSink {
        void updateStatus(String title, String message);

        void dismiss();
    }

    private static final Object LOCK = new Object();
    @Nullable
    private static WeakReference<UiSink> sinkRef;
    @Nullable
    private static Runnable cancelAction;
    private static String lastTitle = "Card Payment";
    private static String lastMessage = "Please wait...";
    private static boolean pendingDismiss;

    private AidlUiHost() {
    }

    static void beginSession(String title, String initialMessage, Runnable onCancel) {
        UiSink sink;
        synchronized (LOCK) {
            pendingDismiss = false;
            lastTitle = title;
            lastMessage = initialMessage;
            cancelAction = onCancel;
            sink = sinkRef != null ? sinkRef.get() : null;
        }
        if (sink != null) {
            sink.updateStatus(title, initialMessage);
        }
    }

    static void attach(UiSink sink) {
        String title;
        String message;
        boolean shouldDismiss;
        synchronized (LOCK) {
            sinkRef = new WeakReference<>(sink);
            title = lastTitle;
            message = lastMessage;
            shouldDismiss = pendingDismiss;
        }
        if (shouldDismiss) {
            sink.dismiss();
        } else {
            sink.updateStatus(title, message);
        }
    }

    static void detach(UiSink sink) {
        synchronized (LOCK) {
            if (sinkRef != null && sinkRef.get() == sink) {
                sinkRef = null;
            }
        }
    }

    static void updateMessage(String message) {
        UiSink sink;
        String title;
        synchronized (LOCK) {
            lastMessage = message;
            title = lastTitle;
            sink = sinkRef != null ? sinkRef.get() : null;
        }
        if (sink != null) {
            sink.updateStatus(title, message);
        }
    }

    static void finishSession() {
        UiSink sink;
        synchronized (LOCK) {
            pendingDismiss = true;
            cancelAction = null;
            sink = sinkRef != null ? sinkRef.get() : null;
        }
        if (sink != null) {
            sink.dismiss();
        }
    }

    static void requestCancel() {
        Runnable action;
        synchronized (LOCK) {
            action = cancelAction;
        }
        if (action != null) {
            action.run();
        }
    }
}
