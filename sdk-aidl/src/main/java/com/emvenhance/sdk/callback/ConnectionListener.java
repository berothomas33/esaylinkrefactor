package com.emvenhance.sdk.callback;

/**
 * Optional listener for observing AIDL service connection lifecycle events.
 */
public interface ConnectionListener {

    void onConnected();

    void onDisconnected();
}
