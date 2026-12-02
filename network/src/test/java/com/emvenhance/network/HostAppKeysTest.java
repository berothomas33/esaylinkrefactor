package com.emvenhance.network;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** HostAppKeys.apiKey against apiKeys the host accepted from the old app. */
public class HostAppKeysTest {

    @Test
    public void apiKeyMatchesTheOldAppForItsTerminal() {
        // The old app's token request from terminal 1850224735, answered 200.
        assertEquals("70D9675A8DB6EFA746D3E46B020280CD", HostAppKeys.apiKey("1850224735"));
    }

    @Test
    public void apiKeyIsTheOneFixedValueUsedBeforeForItsTerminal() {
        assertEquals("70D9411520B6EFA746D3E46B020280CD", HostAppKeys.apiKey("1850040898"));
    }

    @Test
    public void everyTerminalHasItsOwnApiKey() {
        assertEquals("70D97D3FAA", HostAppKeys.apiKey("1850382212").substring(0, 10));
    }

    @Test
    public void padsWithFUpTo32() {
        assertEquals("1850224735ffffffffffffffffffffff", HostAppKeys.padSerialNumber("1850224735"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void aSerialThatIsNotHexFails() {
        HostAppKeys.apiKey("18502X4735");
    }

    @Test(expected = IllegalArgumentException.class)
    public void aSerialLongerThan32Fails() {
        HostAppKeys.apiKey("123456789012345678901234567890123");
    }
}
