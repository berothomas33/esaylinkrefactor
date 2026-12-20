package com.emvenhance.core.host;

import androidx.annotation.Nullable;
import com.emvenhance.core.emv.IssuerResponseFields;

/**
 * The bank's answer as the card needs it, read the same way whichever way the bank was called:
 * :network's own call ({@code SaleCommunicationBehavior}) or the host app's call handed back
 * through the SDK ({@code completeTransaction}). Moved from
 * {@code SaleCommunicationBehavior.toAuthResult}; the rules are its own:
 * <ul>
 *   <li>no response code: failed (the bank's answer is not usable);</li>
 *   <li>a code of zeros ("0", "00"): approved, response code "00", with the ARPC and the issuer
 *       scripts;</li>
 *   <li>any other code, a number or not: declined with that code as it came. A decline carries
 *       no ARPC and no scripts, as before.</li>
 * </ul>
 */
public final class HostAnswer {

    private HostAnswer() {
    }

    /** The answer, its issuer data read from the host's chip data (91, 71, 72). */
    public static AuthResult fromChipData(@Nullable String responseCode,
            @Nullable String authCode, @Nullable String message, @Nullable String chipData) {
        return of(responseCode, authCode, message,
                IssuerResponseFields.arpc(chipData), IssuerResponseFields.issuerScript(chipData));
    }

    /** The answer, its issuer data already read. */
    public static AuthResult of(@Nullable String responseCode, @Nullable String authCode,
            @Nullable String message, @Nullable byte[] arpc, @Nullable byte[] issuerScript) {
        String code = responseCode != null ? responseCode.trim() : "";
        if (code.isEmpty()) {
            return AuthResult.failed("Online failed: the host's answer has no response code");
        }
        if (!isApproval(code)) {
            return AuthResult.declined(code, message != null ? message : "Declined");
        }
        return AuthResult.approved(authCode != null ? authCode : "", "00", arpc, issuerScript);
    }

    /** Zero, however it is written: "0", "00". */
    private static boolean isApproval(String code) {
        for (int i = 0; i < code.length(); i++) {
            if (code.charAt(i) != '0') {
                return false;
            }
        }
        return true;
    }
}
