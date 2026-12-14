package com.emvenhance;

import android.app.Application;
import android.util.Log;
import com.emvenhance.network.SaleCommunicationBehavior;
import com.emvenhance.network.env.EnvironmentProvider;
import com.emvenhance.sdk.EmvOrchestration;
import com.emvenhance.sdk.EmvTerminalClient;

/**
 * The demo is a host app of the EMV SDK, set up the way momkn_card_acceptance is: its own
 * Application, {@link EmvOrchestration#init} first, and its own conversation with the bank
 * (:network).
 */
public class EmvEnhanceApp extends Application {

    private static final String TAG = "EmvEnhanceApp";

    private SaleCommunicationBehavior bank;

    @Override
    public void onCreate() {
        super.onCreate();

        Log.i(TAG, "vendor=" + BuildConfig.VENDOR + " baseUrl=" + BuildConfig.baseUrl);
        EnvironmentProvider.setBaseUrl(BuildConfig.baseUrl);
        EmvOrchestration.init(this);
        // Create the terminal now: the PED keys and the serial number need the vendor SDK up.
        EmvTerminalClient.getInstance(this);
        DemoDevice.installHostKeys();
    }

    /** The bank: sale / refund, acknowledgement and reversal, the same calls the acceptance app makes. */
    public synchronized SaleCommunicationBehavior bank() {
        if (bank == null) {
            bank = new SaleCommunicationBehavior(this, DemoDevice.serialNumber());
        }
        return bank;
    }
}
