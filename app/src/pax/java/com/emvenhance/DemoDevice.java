package com.emvenhance;

import com.emvenhance.network.crypto.PedEnvelopeCrypto;
import com.emvenhance.network.onboarding.OnboardingState;
import com.emvenhance.vendor.pax.PaxHardwarePermissions;
import com.emvenhance.vendor.pax.PaxMasterKey;
import com.emvenhance.vendor.pax.PaxTerminalKeys;
import com.pax.poslib.model.ModelInfo;

/**
 * The demo app's own device access on PAX, as a host app has its own (momkn_card_acceptance:
 * its {@code pax} module). Everything else on the terminal goes through the EMV SDK.
 */
public final class DemoDevice {

    private DemoDevice() {
    }

    /** Call after {@code EmvOrchestration.init} has created the terminal (the PAX SDK is up). */
    public static String serialNumber() {
        return ModelInfo.getInstance().getSN();
    }

    public static String[] requiredPermissions() {
        return PaxHardwarePermissions.all();
    }

    /** Gives :network the PED keys it seals requests with (TDK / TPK) and the POS master key. */
    public static void installHostKeys() {
        OnboardingState.useMasterKey(new PaxMasterKey());
        PedEnvelopeCrypto.useKeys(new PaxTerminalKeys());
    }
}
