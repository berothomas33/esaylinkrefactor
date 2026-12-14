package com.emvenhance.sdk.model;

/**
 * Online PIN block encryption algorithm requested for a transaction.
 */
public enum PinBlockEncryptType {

    DES((byte) 0),
    AES((byte) 1);

    private final byte value;

    PinBlockEncryptType(byte value) {
        this.value = value;
    }

    public byte getValue() {
        return value;
    }

    public static PinBlockEncryptType fromValue(byte value) {
        return value == AES.value ? AES : DES;
    }
}
