package com.emvenhance.vendor;

import android.app.Application;
import android.os.SystemClock;
import com.emvenhance.core.util.EasyLog;
import androidx.annotation.NonNull;
import com.emvenhance.core.terminal.PosTerminal;
import com.emvenhance.emvflow.runtime.EmvFlowRuntime;
import com.emvenhance.network.crypto.PedEnvelopeCrypto;
import com.emvenhance.network.onboarding.OnboardingState;
import com.emvenhance.vendor.pax.PaxMasterKey;
import com.emvenhance.vendor.pax.PaxTerminal;
import com.emvenhance.vendor.pax.PaxTerminalKeys;
import com.pax.commonlib.utils.LogUtils;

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
        try {
            PaxMasterKey.generatePOSMasterKey(application);
            EasyLog.i("0.4", "PAX", "POS master key written");
        } catch (Exception e) {
            LogUtils.e("TerminalFactory", "POS master key not written: " + e.getClass().getSimpleName());
            EasyLog.w("0.4", "PAX", "POS master key not written: " + e.getClass().getSimpleName()
                    + " " + e.getMessage());
        }
        OnboardingState.useMasterKey(new PaxMasterKey());
        PedEnvelopeCrypto.useKeys(new PaxTerminalKeys());
        EasyLog.i("0.4", "PAX", "PED keys handed to :network (master key, TDK / TPK)");
        PosTerminal terminal = new PaxTerminal();
        EasyLog.i("0.4", "PAX", "PAX terminal created in "
                + (SystemClock.elapsedRealtime() - start) + " ms");
        return terminal;
    }
}
