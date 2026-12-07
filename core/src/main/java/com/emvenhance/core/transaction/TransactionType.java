package com.emvenhance.core.transaction;

public enum TransactionType {

    SALE("000000", "Sale"),

    CASH_IN("010000", "Cash In"),

    /** Mastercard Single Tap: online PIN capture after RC 90 on a contactless sale. */
    SINGLE_TAP_PIN("030000", "Single Tap PIN"),

    REFUND("200000", "Refund");

    private final String procCode;
    private final String label;

    TransactionType(String procCode, String label) {
        this.procCode = procCode;
        this.label = label;
    }

    public String getProcCode() {
        return procCode;
    }

    public String getLabel() {
        return label;
    }
}
