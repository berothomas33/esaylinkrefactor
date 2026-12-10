package com.emvenhance.sdk.callback;

/**
 * Kept so existing {@code connect(listener)} calls still compile: in-process, {@code onConnected()}
 * is called at once and the terminal never disconnects on its own.
 */
public interface ConnectionListener {

    void onConnected();

    void onDisconnected();
}
