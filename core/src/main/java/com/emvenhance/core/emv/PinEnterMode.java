package com.emvenhance.core.emv;

/**
 * The cardholder verification the card ended with. The byte values are EasyLink's and the host's
 * CVM codes; the SDK returns this type to the host app unchanged
 * ({@code TransResponse.getPinEnterMode()}).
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
