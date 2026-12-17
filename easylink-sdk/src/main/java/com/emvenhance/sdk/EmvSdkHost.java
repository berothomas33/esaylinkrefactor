package com.emvenhance.sdk;

import android.content.Context;
import androidx.annotation.NonNull;
import com.emvenhance.core.terminal.PosTerminal;
import io.reactivex.rxjava3.core.Observable;

/**
 * The SDK's terminal for a host that needs more than the EasyLink API: the demo app's EMV
 * parameter, country, print and APDU trace screens. Not part of EasyLink; momkn_card_acceptance
 * does not use it.
 *
 * <p>There is one terminal per process, created by {@link EmvTerminalClient#getInstance(Context)}.
 * A host must not create a second one with {@code TerminalFactory.create}: two terminals would
 * each have their own busy lock and set up the vendor's kernel twice.
 */
public final class EmvSdkHost {

    private EmvSdkHost() {
    }

    /** The terminal {@link EmvTerminalClient} runs its transactions on. */
    @NonNull
    public static PosTerminal terminal(@NonNull Context context) {
        return client(context).terminal();
    }

    /**
     * The transactions {@code startTransaction} starts after the subscription. Each one's
     * {@code steps()} replays from its start, so a subscriber sees all of them, outcome details
     * included (TVR, TAC / IAC denial, ICC data).
     */
    @NonNull
    public static Observable<PosTerminal.Transaction> transactions(@NonNull Context context) {
        return client(context).transactions();
    }

    private static EmvTerminalClient client(Context context) {
        return (EmvTerminalClient) EmvTerminalClient.getInstance(context);
    }
}
