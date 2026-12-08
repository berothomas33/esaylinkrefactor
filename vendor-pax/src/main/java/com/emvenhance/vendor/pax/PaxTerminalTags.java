package com.emvenhance.vendor.pax;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.pax.emvbase.param.EmvProcessParam;
import com.pax.emvbase.param.clss.AmexAid;
import com.pax.emvbase.param.clss.BaseAid;
import com.pax.emvbase.param.clss.BaseParam;
import com.pax.emvbase.param.clss.PayPassAid;
import com.pax.emvbase.param.clss.PayWaveAid;
import com.pax.emvbase.param.contact.EmvAid;
import com.pax.emvbase.process.enums.CvmResultEnum;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Terminal-side Field 55 tags the PAX kernels don't always keep in their TLV store, rebuilt
 * from the terminal's own configuration.
 *
 * <p>The contactless kernels (notably PayWave / qVSDC) never put 9F33, 9F35, 9F09, 9F1E, 9F21 or
 * 9F34 in the TLV store, so {@code getTlv} returns nothing and the host gets a Field 55 without
 * them. EasyLink sent them; acquirers expect them. These values are only used when the kernel
 * returns nothing for the tag — a value the kernel has always wins.
 *
 * <p>Card-sourced tags (9F42, 9F63) and counters this terminal doesn't keep (9F41, 9F53) are
 * deliberately not invented here.
 */
final class PaxTerminalTags {

    static final int APP_VERSION_NUMBER = 0x9F09;
    static final int IFD_SERIAL_NUMBER = 0x9F1E;
    static final int TRANSACTION_TIME = 0x9F21;
    static final int TERMINAL_CAPABILITIES = 0x9F33;
    static final int CVM_RESULTS = 0x9F34;
    static final int TERMINAL_TYPE = 0x9F35;

    /** Everything the terminal needs to answer for a tag the kernel left empty. */
    static final class Context {
        @Nullable final EmvProcessParam params;
        @Nullable final byte[] selectedAid;
        final boolean contactless;
        @Nullable final CvmResultEnum cvmResult;
        @Nullable final byte[] transTime;
        @Nullable final String serialNumber;

        Context(@Nullable EmvProcessParam params, @Nullable byte[] selectedAid, boolean contactless,
                @Nullable CvmResultEnum cvmResult, @Nullable byte[] transTime,
                @Nullable String serialNumber) {
            this.params = params;
            this.selectedAid = selectedAid;
            this.contactless = contactless;
            this.cvmResult = cvmResult;
            this.transTime = transTime;
            this.serialNumber = serialNumber;
        }
    }

    private PaxTerminalTags() {
    }

    /** The terminal's value for {@code tag}, or {@code null} when it has none to offer. */
    @Nullable
    static byte[] resolve(int tag, @NonNull Context ctx) {
        switch (tag) {
            case TERMINAL_CAPABILITIES:
                return terminalCapabilities(ctx);
            case TERMINAL_TYPE:
                return terminalType(ctx);
            case APP_VERSION_NUMBER:
                return appVersion(ctx);
            case IFD_SERIAL_NUMBER:
                return ifdSerialNumber(ctx.serialNumber);
            case TRANSACTION_TIME:
                return ctx.transTime != null && ctx.transTime.length == 3
                        ? ctx.transTime.clone() : null;
            case CVM_RESULTS:
                // The contact kernel always produces 9F34; only contactless needs it rebuilt.
                return ctx.contactless ? cvmResults(ctx.cvmResult) : null;
            default:
                return null;
        }
    }

    // ---- 9F33 ------------------------------------------------------------------------------

    @Nullable
    private static byte[] terminalCapabilities(Context ctx) {
        if (ctx.contactless) {
            BaseAid clss = contactlessAid(ctx);
            if (clss instanceof PayWaveAid) {
                byte[] cap = ((PayWaveAid) clss).getTerminalCapability();
                if (hasLength(cap, 3)) {
                    return Arrays.copyOf(cap, 3);
                }
            } else if (clss instanceof PayPassAid) {
                byte[] cap = payPassCapabilities((PayPassAid) clss, ctx.cvmResult);
                if (cap != null) {
                    return cap;
                }
            } else if (clss instanceof AmexAid) {
                byte[] cap = ((AmexAid) clss).getTermCapability();
                if (hasLength(cap, 3)) {
                    return Arrays.copyOf(cap, 3);
                }
            }
        }
        EmvAid contact = contactAid(ctx);
        byte[] cap = contact != null ? contact.getTerminalCapability() : null;
        return hasLength(cap, 3) ? Arrays.copyOf(cap, 3) : null;
    }

    /**
     * Mastercard builds 9F33 from Card Data Input Capability (DF8117), the CVM Capability that
     * applied — CVM Required (DF8118) or No CVM Required (DF8119) — and Security Capability
     * (DF811F).
     */
    @Nullable
    private static byte[] payPassCapabilities(PayPassAid aid, @Nullable CvmResultEnum cvm) {
        byte[] input = aid.getCardDataInput();
        byte[] cvmCap = cvm == null || cvm == CvmResultEnum.CVM_NO_CVM
                ? aid.getNoCvmRequired() : aid.getCvmRequired();
        byte[] security = aid.getSecurityCapability();
        if (!hasLength(input, 1) || !hasLength(cvmCap, 1) || !hasLength(security, 1)) {
            return null;
        }
        return new byte[]{input[0], cvmCap[0], security[0]};
    }

    // ---- 9F35 ------------------------------------------------------------------------------

    @Nullable
    private static byte[] terminalType(Context ctx) {
        if (ctx.contactless) {
            BaseAid clss = contactlessAid(ctx);
            if (clss != null && clss.getTermType() != 0) {
                return new byte[]{clss.getTermType()};
            }
        }
        EmvAid contact = contactAid(ctx);
        if (contact != null && contact.getTerminalType() != 0) {
            return new byte[]{contact.getTerminalType()};
        }
        return null;
    }

    // ---- 9F09 ------------------------------------------------------------------------------

    @Nullable
    private static byte[] appVersion(Context ctx) {
        if (ctx.contactless) {
            BaseAid clss = contactlessAid(ctx);
            byte[] version = clss != null ? clss.getVersion() : null;
            if (hasLength(version, 2)) {
                return Arrays.copyOf(version, 2);
            }
        }
        EmvAid contact = contactAid(ctx);
        byte[] version = contact != null ? contact.getTerminalAIDVersion() : null;
        return hasLength(version, 2) ? Arrays.copyOf(version, 2) : null;
    }

    // ---- 9F1E ------------------------------------------------------------------------------

    /** Interface Device Serial Number: an8 — the last 8 characters of the terminal serial. */
    @Nullable
    static byte[] ifdSerialNumber(@Nullable String serial) {
        if (serial == null) {
            return null;
        }
        String trimmed = serial.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder(trimmed.length() > 8
                ? trimmed.substring(trimmed.length() - 8) : trimmed);
        while (sb.length() < 8) {
            sb.insert(0, '0');
        }
        return sb.toString().getBytes(StandardCharsets.US_ASCII);
    }

    // ---- 9F34 ------------------------------------------------------------------------------

    /**
     * CVM Results (method, condition, result) for the CVM the contactless kernel chose. Consumer
     * device CVM has no terminal-side CVM code, so it is left out rather than misreported.
     */
    @Nullable
    static byte[] cvmResults(@Nullable CvmResultEnum cvm) {
        if (cvm == null) {
            return null;
        }
        switch (cvm) {
            case CVM_NO_CVM:
                // 1F No CVM required, 00 always, 02 successful
                return new byte[]{0x1F, 0x00, 0x02};
            case CVM_ONLINE_PIN:
            case CVM_ONLINE_PIN_SIG:
                // 42 enciphered PIN online (apply next if unsuccessful), 03 if supported, 00 unknown
                return new byte[]{0x42, 0x03, 0x00};
            case CVM_SIG:
                // 1E signature, 03 if supported, 00 unknown
                return new byte[]{0x1E, 0x03, 0x00};
            default:
                return null;
        }
    }

    // ---- AID lookup ------------------------------------------------------------------------

    @Nullable
    private static EmvAid contactAid(Context ctx) {
        if (ctx.params == null || ctx.selectedAid == null || ctx.params.getEmvAidList() == null) {
            return null;
        }
        EmvAid best = null;
        for (EmvAid aid : ctx.params.getEmvAidList()) {
            byte[] id = aid != null ? aid.getApplicationID() : null;
            if (matches(id, ctx.selectedAid)
                    && (best == null || id.length > best.getApplicationID().length)) {
                best = aid;
            }
        }
        return best;
    }

    @Nullable
    private static BaseAid contactlessAid(Context ctx) {
        if (ctx.params == null || ctx.selectedAid == null) {
            return null;
        }
        EmvProcessParam p = ctx.params;
        List<BaseParam<?>> schemes = new ArrayList<>();
        schemes.add(p.getPayWaveParam());
        schemes.add(p.getPayPassParam());
        schemes.add(p.getAmexParam());
        schemes.add(p.getDpasParam());
        schemes.add(p.getJcbParam());
        schemes.add(p.getMirParam());
        schemes.add(p.getPbocParam());
        schemes.add(p.getPureParam());
        schemes.add(p.getRuPayParam());
        schemes.add(p.getEftParam());
        BaseAid best = null;
        for (BaseParam<?> scheme : schemes) {
            if (scheme == null || scheme.getAidList() == null) {
                continue;
            }
            for (BaseAid aid : scheme.getAidList()) {
                byte[] id = aid != null ? aid.getAid() : null;
                if (matches(id, ctx.selectedAid)
                        && (best == null || id.length > best.getAid().length)) {
                    best = aid;
                }
            }
        }
        return best;
    }

    /** A configured AID matches the selected one exactly or as its prefix (partial selection). */
    static boolean matches(@Nullable byte[] configured, @NonNull byte[] selected) {
        return configured != null && configured.length > 0 && configured.length <= selected.length
                && Arrays.equals(configured, Arrays.copyOf(selected, configured.length));
    }

    private static boolean hasLength(@Nullable byte[] value, int min) {
        return value != null && value.length >= min;
    }
}
