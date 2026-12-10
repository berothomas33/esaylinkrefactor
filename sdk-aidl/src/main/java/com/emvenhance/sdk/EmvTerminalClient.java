package com.emvenhance.sdk;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Entry point of the EMV terminal API for the host app (e.g. {@code momkn_card_acceptance}).
 *
 * <p>The terminal runs inside the host app's own process: {@code EmvOrchestration.init(app)}
 * installs the factory once from {@code Application.onCreate}, and {@link #getInstance(Context)}
 * returns the one client it creates. There is no server APK, no binding and no Binder hop.
 */
public final class EmvTerminalClient {

    private static final Object SINGLETON_LOCK = new Object();
    @Nullable
    private static InProcessFactory inProcessFactory;
    @Nullable
    private static EmvTerminalClientInterface inProcessInstance;

    /** Creates the in-process terminal client. Installed by {@code EmvOrchestration.init}. */
    public interface InProcessFactory {

        @NonNull
        EmvTerminalClientInterface create(@NonNull Context context);
    }

    private EmvTerminalClient() {
    }

    /**
     * Returns the process-wide client.
     *
     * @throws IllegalStateException when {@code EmvOrchestration.init(app)} has not been called:
     *         there is nothing else to fall back on, so the mistake shows on the first call.
     */
    @NonNull
    public static EmvTerminalClientInterface getInstance(@NonNull Context context) {
        synchronized (SINGLETON_LOCK) {
            if (inProcessFactory == null) {
                throw new IllegalStateException(
                        "EMV terminal not initialised: call EmvOrchestration.init(application)"
                                + " from Application.onCreate before EmvTerminalClient.getInstance");
            }
            if (inProcessInstance == null) {
                inProcessInstance = inProcessFactory.create(context.getApplicationContext());
            }
            return inProcessInstance;
        }
    }

    /** Installs the in-process factory; a client created before is dropped. */
    public static void installInProcessFactory(@NonNull InProcessFactory factory) {
        synchronized (SINGLETON_LOCK) {
            inProcessFactory = factory;
            inProcessInstance = null;
        }
    }
}
