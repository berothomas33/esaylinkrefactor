package com.emvenhance.sdk.model;

/**
 * Standard string result codes returned in {@link com.emvenhance.sdk.dto.BaseResponse}.
 */
public final class ResultCode {

    private ResultCode() {
    }

    /** Operation / 2nd GAC succeeded (matches EasyLink's {@code "0"} convention). */
    public static final String SUCCESS = "0";

    /** Missing or empty transaction amount. */
    public static final String INVALID_AMOUNT = "701";

    /** Malformed or invalid request parameter. */
    public static final String INVALID_REQUEST = "702";

    /** Was: the server APK could not be bound. Never returned in-process; kept so host code still compiles. */
    public static final String SERVICE_NOT_CONNECTED = "704";

    /** Another transaction is already running on the terminal. */
    public static final String TERMINAL_BUSY = "705";

    /** Transaction was cancelled by the cardholder or caller. */
    public static final String CANCELLED = "706";

    /** Was: a Binder failure. Never returned in-process; kept so host code still compiles. */
    public static final String REMOTE_ERROR = "707";

    /** No transaction is waiting for {@code completeTransaction} (magstripe and manual never wait). */
    public static final String NO_PENDING_TRANSACTION = "708";

    /** Transaction or issuer script execution declined / failed. */
    public static final String TRANSACTION_FAILED = "709";

    /** EMV parameter update failed. */
    public static final String PARAM_UPDATE_FAILED = "710";

    /** Was: the caller lacked the service permission. Never returned in-process; kept so host code still compiles. */
    public static final String UNAUTHORIZED_CALLER = "711";
}
