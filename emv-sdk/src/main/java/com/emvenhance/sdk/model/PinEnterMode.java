package com.emvenhance.sdk.model;

/**
 * CVM / PIN entry mode reported on a transaction result.
 * Indices match {@code momkn_card_acceptance}'s {@code PinEnterMode} and host CVM codes.
 */
public enum PinEnterMode {

    NO_CVM((byte) 0),
    SIGNATURE((byte) 1),
    ONLINE((byte) 2),
    OFFLINE((byte) 3),
    CUSTOMER_DEVICE((byte) 4),
    UNRECOGNIZED_CVM((byte) -1);

    private final byte index;

    PinEnterMode(byte index) {
        this.index = index;
    }

    public byte getIndex() {
        return index;
    }

    public static PinEnterMode fromIndex(byte index) {
        for (PinEnterMode mode : values()) {
            if (mode.index == index) {
                return mode;
            }
        }
        return UNRECOGNIZED_CVM;
    }
}
