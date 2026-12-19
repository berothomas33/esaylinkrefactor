package com.emvenhance.core.host;

import androidx.annotation.Nullable;

public final class AuthResult {

    private final boolean approved;
    private final boolean failed;
    private final boolean notSent;
    private final boolean pinRequired;
    private final boolean handedToHost;
    private final String authCode;
    private final String responseCode;
    private final String message;
    @Nullable
    private final byte[] arpc;
    @Nullable
    private final byte[] issuerScript;

    private AuthResult(boolean approved, boolean failed, @Nullable String authCode,
            @Nullable String responseCode, @Nullable String message,
            @Nullable byte[] arpc, @Nullable byte[] issuerScript) {
        this(approved, failed, false, false, false, authCode, responseCode, message, arpc,
                issuerScript);
    }

    private AuthResult(boolean approved, boolean failed, boolean notSent, boolean pinRequired,
            boolean handedToHost, @Nullable String authCode, @Nullable String responseCode,
            @Nullable String message, @Nullable byte[] arpc, @Nullable byte[] issuerScript) {
        this.approved = approved;
        this.failed = failed;
        this.notSent = notSent;
        this.pinRequired = pinRequired;
        this.handedToHost = handedToHost;
        this.authCode = authCode;
        this.responseCode = responseCode;
        this.message = message;
        this.arpc = arpc;
        this.issuerScript = issuerScript;
    }

    public static AuthResult approved(String authCode, String responseCode,
            @Nullable byte[] arpc, @Nullable byte[] issuerScript) {
        return new AuthResult(true, false, authCode, responseCode, "Approved", arpc, issuerScript);
    }

    public static AuthResult declined(String responseCode, String message) {
        return new AuthResult(false, false, null, responseCode, message, null, null);
    }

    public static AuthResult failed(String message) {
        return new AuthResult(false, true, null, null, message, null, null);
    }

    public static AuthResult notSent(String message) {
        return new AuthResult(false, true, true, false, false, null, null, message, null, null);
    }

    /**
     * Mastercard Single Tap: the host wants the PIN for a contactless sale that went online
     * without one. Not approved and not failed — nothing to reverse; the same sale goes again
     * with the PIN (no second tap).
     */
    public static AuthResult pinRequired(String responseCode, String message) {
        return new AuthResult(false, false, false, true, false, null, responseCode, message, null,
                null);
    }

    /**
     * Not the bank's answer: the card data went to the calling app, which talks to the bank itself
     * and closes the sale there (the EMV SDK's contactless, magstripe and Single Tap PIN path).
     * The kernel still needs an online result to finish with the card, so it reads as approved
     * ("00", no ARPC, no scripts); {@link #isHandedToHost()} says that nobody approved anything yet.
     */
    public static AuthResult handedToHost(String message) {
        return new AuthResult(true, false, false, false, true, "", "00", message, null, null);
    }

    public boolean isApproved() {
        return approved;
    }

    public boolean isFailed() {
        return failed;
    }

    public boolean isNotSent() {
        return notSent;
    }

    public boolean isPinRequired() {
        return pinRequired;
    }

    /** See {@link #handedToHost(String)}: approved only for the kernel, the bank is the caller's. */
    public boolean isHandedToHost() {
        return handedToHost;
    }

    @Nullable
    public String getAuthCode() {
        return authCode;
    }

    @Nullable
    public String getResponseCode() {
        return responseCode;
    }

    @Nullable
    public String getMessage() {
        return message;
    }

    @Nullable
    public byte[] getArpc() {
        return arpc;
    }

    @Nullable
    public byte[] getIssuerScript() {
        return issuerScript;
    }
}
