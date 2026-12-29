package com.emvenhance.vendor;

import android.app.Application;
import android.os.SystemClock;
import androidx.annotation.NonNull;
import com.emvenhance.core.terminal.PosTerminal;
import com.emvenhance.core.util.EasyLog;
import com.emvenhance.emvflow.runtime.EmvFlowRuntime;
import com.emvenhance.vendor.pax.PaxTerminal;

public final class TerminalFactory {

    private TerminalFactory() {
    }

    @NonNull
    public static PosTerminal create(Application application) {
        long start = SystemClock.elapsedRealtime();
        EasyLog.i("0.4", "PAX", "TerminalFactory.create: starting the PAX runtime (Neptune DAL)");
        EmvFlowRuntime.init(application);
        EasyLog.i("0.4", "PAX", "PAX runtime ready=" + EmvFlowRuntime.isReady() + " after "
                + (SystemClock.elapsedRealtime() - start) + " ms");
        // Do NOT generate/erase the POS master key at PED index 0x20 here: host apps such as
        // momkn_card_acceptance manage PED 0x20 themselves (and encrypt service_account under it
        // before calling EmvTerminalClient.getInstance()). Standalone callers that actually use
        // PosTerminal.masterKey() initialize PED 0x20 lazily inside PaxTerminal.masterKey().
        PosTerminal terminal = new PaxTerminal();
        EasyLog.i("0.4", "PAX", "PAX terminal created in "
                + (SystemClock.elapsedRealtime() - start) + " ms");
        return terminal;
    }
}
