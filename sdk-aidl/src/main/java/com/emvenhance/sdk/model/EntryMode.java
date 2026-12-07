package com.emvenhance.sdk.model;

/**
 * Bitmask flags for allowed card entry modes on {@link com.emvenhance.sdk.dto.TransRequest}.
 * Combine with bitwise OR, e.g. {@code (byte) (EntryMode.MAG.mode | EntryMode.INSERT.mode | EntryMode.CLSS.mode)}.
 */
public enum EntryMode {

    MAG((byte) 0x01),
    INSERT((byte) 0x02),
    CLSS((byte) 0x04),
    KEY_ENTRY((byte) 0x08);

    public final byte mode;

    EntryMode(byte mode) {
        this.mode = mode;
    }

    public boolean isEnabledIn(byte mask) {
        return (mask & mode) != 0;
    }

    public static byte allCardReaders() {
        return (byte) (MAG.mode | INSERT.mode | CLSS.mode);
    }

    public static byte all() {
        return (byte) (MAG.mode | INSERT.mode | CLSS.mode | KEY_ENTRY.mode);
    }
}
