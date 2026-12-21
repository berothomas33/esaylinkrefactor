package com.emvenhance.sdk.dto;

import android.os.Parcel;
import android.os.Parcelable;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Host authorization response passed to {@code completeTransaction}: the bank's answer for an
 * inserted chip card (2nd GENERATE AC and issuer scripts) or a tap.
 * Mirrors EasyLink's {@code CompleteTransRequest} used by {@code momkn_card_acceptance}.
 */
public final class CompleteTransRequest implements Parcelable {

    /** Online authorization succeeded (host approved). */
    public static final String ONLINE_AUTH_APPROVED = "00";
    /** Online authorization declined by host. */
    public static final String ONLINE_AUTH_DENIED = "1";
    /** Unable to go online / host timeout. */
    public static final String ONLINE_AUTH_FAILED = "2";
    /**
     * The bank wants the PIN for a tap that went online without one (Single Tap). The sale goes
     * again with the PIN, in the same transaction and with no second tap: the PIN block comes back
     * as the answer to this {@code completeTransaction}, then the final answer is a new
     * {@code completeTransaction}. For a chip card it ends as a decline.
     */
    public static final String ONLINE_AUTH_PIN_REQUIRED = "3";

    @Nullable
    private String field55;
    @Nullable
    private String issuerAuthData;
    @Nullable
    private String issuerScript71;
    @Nullable
    private String issuerScript72;
    @Nullable
    private String onlineAuthResult;
    @Nullable
    private String responseCode;
    @Nullable
    private String authCode;

    public CompleteTransRequest() {
    }

    private CompleteTransRequest(Parcel in) {
        this.field55 = in.readString();
        this.issuerAuthData = in.readString();
        this.issuerScript71 = in.readString();
        this.issuerScript72 = in.readString();
        this.onlineAuthResult = in.readString();
        this.responseCode = in.readString();
        this.authCode = in.readString();
    }

    @Nullable
    public String getField55() {
        return field55;
    }

    public void setField55(@Nullable String field55) {
        this.field55 = field55;
    }

    @Nullable
    public String getIssuerAuthData() {
        return issuerAuthData;
    }

    /** EMV tag {@code 91} (ARPC) hex string, or empty string when absent. */
    public void setIssuerAuthData(@Nullable String issuerAuthData) {
        this.issuerAuthData = issuerAuthData;
    }

    @Nullable
    public String getIssuerScript71() {
        return issuerScript71;
    }

    /** EMV tag {@code 71} (Issuer Script Template 1) hex string, or empty string when absent. */
    public void setIssuerScript71(@Nullable String issuerScript71) {
        this.issuerScript71 = issuerScript71;
    }

    @Nullable
    public String getIssuerScript72() {
        return issuerScript72;
    }

    /** EMV tag {@code 72} (Issuer Script Template 2) hex string, or empty string when absent. */
    public void setIssuerScript72(@Nullable String issuerScript72) {
        this.issuerScript72 = issuerScript72;
    }

    @Nullable
    public String getOnlineAuthResult() {
        return onlineAuthResult;
    }

    /**
     * {@code "00"} / tag 8A approved, {@code "1"} declined, {@code "2"} failed/timeout, or
     * {@code "3"} PIN required (Single Tap).
     */
    public void setOnlineAuthResult(@Nullable String onlineAuthResult) {
        this.onlineAuthResult = onlineAuthResult;
    }

    @Nullable
    public String getResponseCode() {
        return responseCode;
    }

    /** ISO-8583 Field 39 / EMV tag {@code 8A} response code (e.g. {@code "00"}). */
    public void setResponseCode(@Nullable String responseCode) {
        this.responseCode = responseCode;
    }

    @Nullable
    public String getAuthCode() {
        return authCode;
    }

    public void setAuthCode(@Nullable String authCode) {
        this.authCode = authCode;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        dest.writeString(field55);
        dest.writeString(issuerAuthData);
        dest.writeString(issuerScript71);
        dest.writeString(issuerScript72);
        dest.writeString(onlineAuthResult);
        dest.writeString(responseCode);
        dest.writeString(authCode);
    }

    public static final Creator<CompleteTransRequest> CREATOR = new Creator<CompleteTransRequest>() {
        @Override
        public CompleteTransRequest createFromParcel(Parcel in) {
            return new CompleteTransRequest(in);
        }

        @Override
        public CompleteTransRequest[] newArray(int size) {
            return new CompleteTransRequest[size];
        }
    };
}
