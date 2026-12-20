package com.emvenhance.vendor.pax;

import androidx.annotation.Nullable;
import com.pax.emvbase.process.contact.CandidateAID;
import com.pax.emvbase.process.entity.IssuerRspData;
import com.pax.emvbase.process.entity.TransResult;
import java.util.List;

final class PaxKernelSession {

    @Nullable
    TransResult transResult;

    @Nullable
    TransResult clsTransResult;

    @Nullable
    String cachedTrack2Data;

    @Nullable
    String clsCachedTrack2Data;

    @Nullable
    byte[] lastOnlinePinBlock;

    @Nullable
    IssuerRspData pendingScripts;

    @Nullable
    List<CandidateAID> candidates;

    @Nullable
    PinRequest pinRequest;

    @Nullable
    PaxPinPad activePinPad;

    @Nullable
    String lastPan;

    @Nullable
    String lastTvr;

    @Nullable
    String lastTacDenial;

    @Nullable
    String lastIacDenial;

    @Nullable
    String lastIccData;

    @Nullable
    String lastTsi;

    @Nullable
    String lastAtc;

    /** 9F26 as the kernel holds it now: the 2nd GENERATE AC's cryptogram once it ran. */
    @Nullable
    String lastCryptogram;

    /** 9F27: what {@link #lastCryptogram} is (TC 0x40, AAC 0x00, ARQC 0x80). */
    @Nullable
    String lastCid;

    /** Mastercard Single Tap: the PIN was asked for once in this attempt — never a second time. */
    boolean singleTapPinEntered;

    /** External Single Tap ("03"): the PAN of the tap before it, for the PIN block (no card here). */
    @Nullable
    String singleTapPan;

    /** True when this attempt is a magstripe fallback after a chip read failure. */
    boolean fallbackAttempt;

    static final class PinRequest {
        final boolean online;
        final boolean supportPinBypass;
        final int leftTimes;

        PinRequest(boolean online, boolean supportPinBypass, int leftTimes) {
            this.online = online;
            this.supportPinBypass = supportPinBypass;
            this.leftTimes = leftTimes;
        }
    }
}
