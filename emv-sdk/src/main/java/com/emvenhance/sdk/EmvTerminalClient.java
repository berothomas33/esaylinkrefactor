package com.emvenhance.sdk;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Entry point to the EMV terminal for host apps.
 *
 * <p>{@link #getInstance(Context)} returns the process-wide terminal client. The terminal runs in
 * the host's own process: call {@link EmvOrchestration#init(android.app.Application)} once from the
 * host's {@code Application.onCreate()} before the first {@code getInstance} call.
 */
public final class EmvTerminalClient {

    private static final Object SINGLETON_LOCK = new Object();
    @Nullable
    private static InProcessFactory inProcessFactory;
    @Nullable
    private static EmvTerminalClientInterface instance;

    /** Creates the process-local terminal client. Installed by {@link EmvOrchestration#init}. */
    interface InProcessFactory {

        @NonNull
        EmvTerminalClientInterface create(@NonNull Context context);
    }

    private EmvTerminalClient() {
    }

    /**
     * Returns the process-wide terminal client.
     *
     * @throws IllegalStateException if {@link EmvOrchestration#init} has not been called yet
     */
    @NonNull
    public static EmvTerminalClientInterface getInstance(@NonNull Context context) {
        synchronized (SINGLETON_LOCK) {
            if (instance == null) {
                if (inProcessFactory == null) {
                    throw new IllegalStateException(
                            "EmvOrchestration.init(application) must be called before "
                                    + "EmvTerminalClient.getInstance()");
                }
                instance = inProcessFactory.create(context.getApplicationContext());
            }
            return instance;
        }
    }

    static void installInProcessFactory(@NonNull InProcessFactory factory) {
        synchronized (SINGLETON_LOCK) {
            inProcessFactory = factory;
            instance = null;
        }
    }
}
