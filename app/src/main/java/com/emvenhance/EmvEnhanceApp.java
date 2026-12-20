package com.emvenhance;

import android.util.Log;
import com.emvenhance.core.host.MasterKey;
import com.emvenhance.core.host.TerminalKeys;
import com.emvenhance.core.terminal.PosTerminal;
import com.emvenhance.core.util.EasyLog;
import com.emvenhance.network.SaleCommunicationBehavior;
import com.emvenhance.network.crypto.PedEnvelopeCrypto;
import com.emvenhance.network.env.EnvironmentProvider;
import com.emvenhance.network.onboarding.OnboardingState;
import com.emvenhance.vendor.TerminalFactory;
import com.emvenhance.vendor.VendorApplication;

/**
 * The demo app on its own, as before the SDK (rki): it creates the terminal and sends its own
 * sales to the bank through :network ({@link #bank()}). The SDK is not in this APK; it is tested
 * as an AAR inside momkn_card_acceptance, and that AAR has no :network.
 */
public class EmvEnhanceApp extends VendorApplication {

    private static final String TAG = "EmvEnhanceApp";

    private PosTerminal terminal;
    private SaleCommunicationBehavior bank;

    @Override
    public void onCreate() {
        super.onCreate();

        Log.i(TAG, "vendor=" + BuildConfig.VENDOR + " baseUrl=" + BuildConfig.baseUrl);
        EnvironmentProvider.setBaseUrl(BuildConfig.baseUrl);
        terminal = TerminalFactory.create(this);
        // :network signs, encrypts and onboards with the PED's keys. The vendor used to hand them
        // over itself; it no longer can (the SDK AAR has no :network), so this app does.
        MasterKey masterKey = terminal.masterKey();
        TerminalKeys terminalKeys = terminal.terminalKeys();
        OnboardingState.useMasterKey(masterKey);
        PedEnvelopeCrypto.useKeys(terminalKeys);
        EasyLog.i("0.4", "APP", "PED keys handed to :network: masterKey="
                + (masterKey != null) + " terminalKeys=" + (terminalKeys != null));
    }

    public PosTerminal getTerminal() {
        return terminal;
    }

    /** The bank for this app's sales: one per process, made at the first sale. */
    public synchronized SaleCommunicationBehavior bank() {
        if (bank == null) {
            bank = new SaleCommunicationBehavior(this, terminal.serialNumber());
        }
        return bank;
    }
}
