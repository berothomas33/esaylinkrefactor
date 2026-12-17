package com.emvenhance.core.card;

/**
 * The card readers a transaction may use, as bits of one mask (EasyLink's entry mode). The host
 * app builds the mask for {@code TransRequest.setEntryMode}; core reads it through
 * {@code TransactionConfig.withAllowedModesMask}. {@link EntryMethod} is the one reader a card was
 * actually read with.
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
