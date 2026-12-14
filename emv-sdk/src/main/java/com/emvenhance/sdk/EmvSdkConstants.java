package com.emvenhance.sdk;

/**
 * Shared constants for binding to the EMV terminal AIDL service.
 */
public final class EmvSdkConstants {

    private EmvSdkConstants() {
    }

    /** Intent action exported by the EMV terminal server Service. */
    public static final String SERVICE_ACTION = "com.emvenhance.sdk.ACTION_EMV_TERMINAL_SERVICE";

    /** Signature-level permission required to bind to the EMV terminal service. */
    public static final String PERMISSION_USE_SERVICE =
            "com.emvenhance.sdk.permission.USE_EMV_TERMINAL_SERVICE";

    /** Processing code for standard purchase / sale. */
    public static final String PROC_CODE_SALE = "00";

    /** Processing code for Mastercard Single Tap online PIN capture. */
    public static final String PROC_CODE_SINGLE_TAP_PIN = "03";

    /** Processing code for refund. */
    public static final String PROC_CODE_REFUND = "20";

    /** Default PED AES TPK slot for non-RKI PEK injection (matches momkn_card_acceptance). */
    public static final byte DEFAULT_KEY_INDEX = 0x01;

    /** Default RKI AES TPK slot (matches develop_rki_pilot). */
    public static final byte RKI_TPK_KEY_INDEX = 0x04;
}
