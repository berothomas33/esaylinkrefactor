package com.emvenhance.sdk;

import android.content.Context;
import androidx.annotation.NonNull;
import com.emvenhance.orchestration.EmvOrchestration;

/**
 * Entry point of the EMV terminal API for the host app (e.g. {@code momkn_card_acceptance}).
 *
 * <p>The terminal runs inside the host app's own process: call
 * {@code EmvOrchestration.init(app)} once from {@code Application.onCreate}, then
 * {@link #getInstance(Context)} returns the one client. There is no server APK, no binding and no
 * Binder hop.
 */
public final class EmvTerminalClient {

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
        return EmvOrchestration.client(context);
    }
}
