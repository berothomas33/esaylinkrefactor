package com.emvenhance;

import android.app.Application;
import android.util.Log;
import com.emvenhance.core.terminal.PosTerminal;
import com.emvenhance.network.env.EnvironmentProvider;
import com.emvenhance.sdk.EmvSdkHost;
import com.emvenhance.sdk.EmvTerminalClient;

/**
 * The demo app is a host of the EMV SDK with its own {@link Application}, like
 * momkn_card_acceptance. It takes no card payments: sales run in momkn_card_acceptance against the
 * SDK AAR. The SDK owns the one terminal; the demo's screens (EMV params, countries, onboarding,
 * print) reach that same terminal through {@link EmvSdkHost}.
 */
public class EmvEnhanceApp extends Application {

    private static final String TAG = "EmvEnhanceApp";

    @Override
    public void onCreate() {
        super.onCreate();

        Log.i(TAG, "vendor=" + BuildConfig.VENDOR + " baseUrl=" + BuildConfig.baseUrl);
        EnvironmentProvider.setBaseUrl(BuildConfig.baseUrl);
        // Creates the terminal now, on the main thread: the vendor gets this Application and the
        // screens find their terminal ready.
        EmvTerminalClient.getInstance(this);
    }

    /** The SDK's terminal, for what the EasyLink API does not cover. */
    public PosTerminal getTerminal() {
        return EmvSdkHost.terminal(this);
    }
}
