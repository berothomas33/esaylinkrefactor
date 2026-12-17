package com.emvenhance.sale;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** How one sale ended, for the sale screen. */
public final class SaleResult {

    public enum Outcome { APPROVED, BANK_DECLINED, CARD_DECLINED, FAILED, CANCELLED, TERMINAL_BUSY }

    @NonNull
    public final Outcome outcome;
    /** Why it was declined, failed or cancelled; null when approved. */
    @Nullable
    public final String reason;
    /** The acknowledgement / reversal sent to the bank, or null when nothing was sent. */
    @Nullable
    public final String closing;

    SaleResult(@NonNull Outcome outcome, @Nullable String reason, @Nullable String closing) {
        this.outcome = outcome;
        this.reason = reason;
        this.closing = closing;
    }

    public boolean isApproved() {
        return outcome == Outcome.APPROVED;
    }
}
