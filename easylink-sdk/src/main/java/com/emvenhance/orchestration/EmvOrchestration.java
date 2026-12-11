package com.emvenhance.orchestration;

import android.app.Application;
import android.content.Context;
import androidx.annotation.NonNull;
import com.emvenhance.core.terminal.PosTerminal;
import androidx.annotation.Nullable;
import com.emvenhance.sdk.EmvTerminalClientInterface;
import com.emvenhance.sdk.SdkLog;
import com.emvenhance.vendor.TerminalFactory;
import com.pax.commonlib.application.BaseApplication;

/**
 * Entry point for the in-process EMV orchestration library.
 *
 * <p>Call {@link #init(Application)} once from the host application's {@code onCreate()} — before
 * the first {@link com.emvenhance.sdk.EmvTerminalClient#getInstance(Context)} call. It wires the
 * PAX SDK to the host {@link Application}; the terminal itself is created on the first
 * {@code getInstance}.
 */
public final class EmvOrchestration {

    private static final Object LOCK = new Object();
    private static volatile boolean initialized;
    @Nullable
    private static EmvTerminalClientInterface client;

    private EmvOrchestration() {
    }

    public static void init(@NonNull Application application) {
        if (initialized) {
            return;
        }
        synchronized (LOCK) {
            if (initialized) {
                return;
            }
            // The PAX SDK reads BaseApplication.getAppContext() everywhere; the host app does not
            // extend BaseApplication, so hand it over explicitly.
            BaseApplication.installHostApplication(application);

            initialized = true;
            SdkLog.i("EmvOrchestration initialized (in-process terminal)");
        }
    }

    /**
     * The process-wide client, created on the first call. Callers use
     * {@link com.emvenhance.sdk.EmvTerminalClient#getInstance(Context)}.
     *
     * @throws IllegalStateException when {@link #init(Application)} has not been called
     */
    @NonNull
    public static EmvTerminalClientInterface client(@NonNull Context context) {
        synchronized (LOCK) {
            if (!initialized) {
                throw new IllegalStateException(
                        "EMV terminal not initialised: call EmvOrchestration.init(application)"
                                + " from Application.onCreate before EmvTerminalClient.getInstance");
            }
            if (client == null) {
                Context app = context.getApplicationContext();
                client = new InProcessTerminalClient(app, createTerminal(app));
            }
            return client;
        }
    }

    private static PosTerminal createTerminal(Context context) {
        Application application = (Application) context.getApplicationContext();
        return TerminalFactory.create(application);
    }
}
