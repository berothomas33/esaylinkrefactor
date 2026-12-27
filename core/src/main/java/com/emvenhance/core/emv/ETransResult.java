package com.emvenhance.core.emv;

/**
 * How the EMV kernel ended the card part of a transaction. Named as in EasyLink ({@code ETransResult},
 * the name card acceptance uses): the SDK returns this type to the host app unchanged
 * ({@code TransResponse.getEmvResult()}).
 */
public enum ETransResult {
    ONLINE_APPROVED,
    ONLINE_DENIED,
    OFFLINE_APPROVED,
    OFFLINE_DENIED,
    EMV_ONLINE_REQUEST,
    ABORT_TERMINATED
}
