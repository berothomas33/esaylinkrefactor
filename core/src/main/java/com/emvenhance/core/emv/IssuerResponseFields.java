package com.emvenhance.core.emv;

import androidx.annotation.Nullable;

/**
 * The issuer's data in the host's chip data: the ARPC (91) and the issuer scripts (71, 72), as
 * values. Moved from :network: the same reading for the bank :network calls and for the bank the
 * host app calls (the SDK's completeTransaction).
 */
public final class IssuerResponseFields {

    private static final String TAG_ARPC = "91";
    private static final String TAG_ISSUER_SCRIPT_1 = "71";
    private static final String TAG_ISSUER_SCRIPT_2 = "72";

    private IssuerResponseFields() {
    }

    @Nullable
    public static byte[] arpc(@Nullable String chipData) {
        return BerTlv.findTag(chipData, TAG_ARPC);
    }

    @Nullable
    public static byte[] issuerScript(@Nullable String chipData) {
        return issuerScript(BerTlv.findTag(chipData, TAG_ISSUER_SCRIPT_1),
                BerTlv.findTag(chipData, TAG_ISSUER_SCRIPT_2));
    }

    /** The scripts as the card gets them: 71's then 72's; either may be missing. */
    @Nullable
    public static byte[] issuerScript(@Nullable byte[] script71, @Nullable byte[] script72) {
        if (script71 == null) {
            return script72;
        }
        if (script72 == null) {
            return script71;
        }
        byte[] result = new byte[script71.length + script72.length];
        System.arraycopy(script71, 0, result, 0, script71.length);
        System.arraycopy(script72, 0, result, script71.length, script72.length);
        return result;
    }
}
