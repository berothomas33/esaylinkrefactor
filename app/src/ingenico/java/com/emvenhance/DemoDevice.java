package com.emvenhance;

/**
 * The demo app's own device access on the ingenico vendor. There is no PED here, so :network gets no
 * keys and online calls fail with its "not onboarded" / missing-key errors.
 */
public final class DemoDevice {

    private DemoDevice() {
    }

    public static String serialNumber() {
        return "";
    }

    public static String[] requiredPermissions() {
        return new String[0];
    }

    public static void installHostKeys() {
    }
}
