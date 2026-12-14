package com.emvenhance.sdk.model;

/**
 * EMV kernel outcome reported on {@link com.emvenhance.sdk.dto.TransResponse}
 * (matches EasyLink's {@code ETransResult} and {@code momkn_card_acceptance}'s {@code TransactionResult}).
 */
public enum EmvTransResult {

    ONLINE_APPROVED,
    ONLINE_DENIED,
    OFFLINE_APPROVED,
    OFFLINE_DENIED,
    EMV_ONLINE_REQUEST,
    ABORT_TERMINATED
}
