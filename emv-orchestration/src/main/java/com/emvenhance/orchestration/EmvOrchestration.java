package com.emvenhance.orchestration;

import android.app.Application;
import android.content.Context;
import androidx.annotation.NonNull;
import com.emvenhance.core.terminal.PosTerminal;
import com.emvenhance.sdk.EmvTerminalClient;
import com.emvenhance.sdk.SdkLog;
import com.emvenhance.vendor.TerminalFactory;
import com.pax.commonlib.application.BaseApplication;

/**
 * Entry point for the in-process EMV orchestration library.
 *
 * <p>Call {@link #init(Application)} once from the host application's {@code onCreate()} — before
 * the first {@link com.emvenhance.sdk.EmvTerminalClient#getInstance(Context)} call. It wires the
 * PAX SDK to the host {@link Application} and installs an in-process terminal factory, so the
 * standard {@code EmvTerminalClient} API keeps working without the separate AIDL server APK.
 */
public final class EmvOrchestration {

    private static final Object LOCK = new Object();
    private static volatile boolean initialized;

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

            EmvTerminalClient.installInProcessFactory(context ->
                    new InProcessTerminalClient(context.getApplicationContext(),
                            createTerminal(context)));

            initialized = true;
            SdkLog.i("EmvOrchestration initialized (in-process terminal)");
        }
    }

    private static PosTerminal createTerminal(Context context) {
        Application application = (Application) context.getApplicationContext();
        return TerminalFactory.create(application);
    }
}
