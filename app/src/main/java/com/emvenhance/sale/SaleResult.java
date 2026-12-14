package com.emvenhance.sale;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** What the result screen shows for one payment. */
public final class SaleResult {

    public enum Outcome { APPROVED, DECLINED, FAILED }

    @NonNull
    public final Outcome outcome;
    @NonNull
    public final String headline;
    @Nullable
    public final String message;
    @Nullable
    public final String responseCode;
    @Nullable
    public final String authCode;
    @Nullable
    public final String maskedPan;
    /** The acknowledgement / reversal sent to the bank, or null when nothing was sent. */
    @Nullable
    public final String closing;

    private SaleResult(@NonNull Outcome outcome, @NonNull String headline,
            @Nullable String message, @Nullable String responseCode, @Nullable String authCode,
            @Nullable String maskedPan, @Nullable String closing) {
        this.outcome = outcome;
        this.headline = headline;
        this.message = message;
        this.responseCode = responseCode;
        this.authCode = authCode;
        this.maskedPan = maskedPan;
        this.closing = closing;
    }

    static SaleResult approved(@Nullable String authCode, @Nullable String maskedPan,
            @Nullable String closing) {
        return new SaleResult(Outcome.APPROVED, "Approved", null, "00", authCode, maskedPan,
                closing);
    }

    static SaleResult declined(@NonNull String headline, @Nullable String message,
            @Nullable String responseCode, @Nullable String maskedPan, @Nullable String closing) {
        return new SaleResult(Outcome.DECLINED, headline, message, responseCode, null, maskedPan,
                closing);
    }

    public static SaleResult failed(@Nullable String message, @Nullable String closing) {
        return new SaleResult(Outcome.FAILED, "Failed", message, null, null, null, closing);
    }
}
