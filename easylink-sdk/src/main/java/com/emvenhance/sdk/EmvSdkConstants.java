package com.emvenhance.sdk;

/**
 * Shared constants of the in-process EMV terminal API.
 */
public final class EmvSdkConstants {

    private EmvSdkConstants() {
    }

    /** Processing code for standard purchase / sale. */
    public static final String PROC_CODE_SALE = "00";

    /**
     * Processing code of a Single Tap PIN in a transaction of its own. Kept for the API; a request
     * with it is refused ({@code ResultCode.INVALID_REQUEST}).
     */
    public static final String PROC_CODE_SINGLE_TAP_PIN = "03";

    /** Processing code for refund. */
    public static final String PROC_CODE_REFUND = "20";

    /** Default PED AES TPK slot for non-RKI PEK injection (matches momkn_card_acceptance). */
    public static final byte DEFAULT_KEY_INDEX = 0x01;

    /** Default RKI AES TPK slot (matches develop_rki_pilot). */
    public static final byte RKI_TPK_KEY_INDEX = 0x04;
}
