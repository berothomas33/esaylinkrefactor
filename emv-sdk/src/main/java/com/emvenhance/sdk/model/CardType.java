package com.emvenhance.sdk.model;

/**
 * Actual card entry type detected during a transaction (matches {@code momkn_card_acceptance}'s {@code CardType}).
 */
public enum CardType {

    NONE((byte) 0),
    MAG((byte) 1),
    FALLBACK((byte) 2),
    INSERT((byte) 3),
    CLSS((byte) 4),
    KEY_ENTRY((byte) 5),
    UNKNOWN((byte) -1);

    public final byte id;

    CardType(byte id) {
        this.id = id;
    }

    public byte getId() {
        return id;
    }

    public static CardType fromId(byte id) {
        for (CardType type : values()) {
            if (type.id == id) {
                return type;
            }
        }
        return UNKNOWN;
    }
}
