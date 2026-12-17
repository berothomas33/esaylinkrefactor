package com.emvenhance;

import android.app.Application;
import android.util.Log;
import com.emvenhance.core.terminal.PosTerminal;
import com.emvenhance.network.SaleCommunicationBehavior;
import com.emvenhance.network.env.EnvironmentProvider;
import com.emvenhance.sdk.EmvSdkHost;
import com.emvenhance.sdk.EmvTerminalClient;
import com.emvenhance.sdk.EmvTerminalClientInterface;

/**
 * The demo is a host app of the EMV SDK, set up the way momkn_card_acceptance is: its own
 * {@link Application}, card payments through {@link EmvTerminalClient}, and its own conversation
 * with the bank (:network). The SDK owns the one terminal; the demo's other screens (EMV params,
 * countries, print, APDU trace) reach that same terminal through {@link EmvSdkHost}.
 */
public class EmvEnhanceApp extends Application {

    private static final String TAG = "EmvEnhanceApp";

    private SaleCommunicationBehavior bank;

    @Override
    public void onCreate() {
        super.onCreate();

        Log.i(TAG, "vendor=" + BuildConfig.VENDOR + " baseUrl=" + BuildConfig.baseUrl);
        EnvironmentProvider.setBaseUrl(BuildConfig.baseUrl);
        // Creates the terminal now, on the main thread: the vendor gets this Application and the
        // screens find their terminal ready.
        EmvTerminalClient.getInstance(this);
    }

    /** The EMV terminal: card payments, as the acceptance app calls them. */
    public EmvTerminalClientInterface getTerminalClient() {
        return EmvTerminalClient.getInstance(this);
    }

    /** The same terminal, for what the EasyLink API does not cover. */
    public PosTerminal getTerminal() {
        return EmvSdkHost.terminal(this);
    }

    /** The bank: sale / refund, acknowledgement and reversal, the calls the acceptance app makes. */
    public synchronized SaleCommunicationBehavior bank() {
        if (bank == null) {
            bank = new SaleCommunicationBehavior(this, getTerminal().serialNumber());
        }
        return bank;
    }
}
