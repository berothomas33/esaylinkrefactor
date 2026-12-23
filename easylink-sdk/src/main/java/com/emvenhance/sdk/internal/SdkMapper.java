package com.emvenhance.sdk.internal;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.card.EntryMethod;
import com.emvenhance.core.emv.EmvTransResult;
import com.emvenhance.core.emv.EmvTransactionResult;
import com.emvenhance.core.emv.IssuerResponseFields;
import com.emvenhance.core.emv.PinEnterMode;
import com.emvenhance.core.host.AuthResult;
import com.emvenhance.core.host.HostAnswer;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.sdk.EmvSdkConstants;
import com.emvenhance.sdk.SdkLog;
import com.emvenhance.sdk.dto.CompleteTransRequest;
import com.emvenhance.sdk.dto.TransRequest;
import com.emvenhance.sdk.dto.TransResponse;
import com.emvenhance.sdk.model.CardType;
import com.emvenhance.sdk.model.PinBlockEncryptType;
import com.emvenhance.sdk.model.ResultCode;
import java.io.ByteArrayOutputStream;
import java.util.Locale;

/**
 * Pure translation layer between the public API DTOs ({@code com.emvenhance.sdk.dto}) and
 * {@code :core} domain objects.
 *
 * <p>EasyLink's processing codes stop here. Core knows SALE / CASH_IN / REFUND only. "03" (a
 * Single Tap PIN in a transaction of its own) is refused: see {@link #isSingleTap(String)}.
 */
public final class SdkMapper {

    private SdkMapper() {
    }

    @NonNull
    public static TransactionConfig toTransactionConfig(@NonNull TransRequest request) {
        String amountStr = request.getAmount();
        if (amountStr == null || amountStr.trim().isEmpty()) {
            throw new InvalidAmountException("Amount is required");
        }
        long amountMinor;
        try {
            amountMinor = Long.parseLong(amountStr.trim());
        } catch (NumberFormatException e) {
            throw new InvalidAmountException("Invalid amount: " + amountStr);
        }
        if (amountMinor < 0) {
            throw new InvalidAmountException("Amount must not be negative");
        }
        if (isSingleTap(request.getProcessingCode())) {
            throw new IllegalArgumentException(
                    "Processing code 03 (Single Tap PIN in a new transaction) is not supported");
        }

        TransactionType type = toTransactionType(request.getProcessingCode());
        int mask = request.getEntryMode() & 0xFF;
        TransactionConfig config = new TransactionConfig(type, amountMinor, EntryMethod.ANY);
        if (mask != 0) {
            config = config.withAllowedModesMask(mask);
        }
        if (request.getTagList() != null && request.getTagList().length > 0) {
            config = config.withTagList(request.getTagList());
        }
        config = config.withPinKeyIndex(request.getKeyIndex())
                .withUseAesPinBlock(request.getPinBlockEncryptType() == PinBlockEncryptType.AES)
                .withReferenceNumber(request.getReferenceNumber())
                .withCurrency(request.getCurrencyLanguage(), request.getCurrencyCountry());
        return config;
    }

    @NonNull
    public static TransactionType toTransactionType(@Nullable String processingCode) {
        if (processingCode == null) {
            return TransactionType.SALE;
        }
        String trimmed = processingCode.trim();
        if (trimmed.startsWith(EmvSdkConstants.PROC_CODE_REFUND) || trimmed.startsWith("09")) {
            return TransactionType.REFUND;
        }
        if (trimmed.startsWith("01")) {
            return TransactionType.CASH_IN;
        }
        return TransactionType.SALE;
    }

    /**
     * EasyLink's processing code "03": a Single Tap PIN in a transaction of its own, after the
     * contactless sale ended. Refused ({@link #toTransactionConfig}: INVALID_REQUEST): the SDK
     * keeps no card from one transaction to the next, and a "03" read as a sale would search for a
     * card again.
     */
    public static boolean isSingleTap(@Nullable String processingCode) {
        return processingCode != null
                && processingCode.trim().startsWith(EmvSdkConstants.PROC_CODE_SINGLE_TAP_PIN);
    }

    @NonNull
    public static TransResponse toTransResponse(@NonNull TransactionConfig sent) {
        TransResponse response = new TransResponse();
        response.setResultCode(ResultCode.SUCCESS);
        response.setResultMessage("Success");
        response.setCardData(sent.getIccData());
        response.setPan(sent.getPan());
        response.setPinBlock(sent.getOnlinePinBlock());

        EmvTransactionResult emv = sent.getEmvResult();
        if (emv == null) {
            response.setCardType(CardType.UNKNOWN);
            response.setPinEnterMode(sent.getOnlinePinBlock() != null
                    ? PinEnterMode.ONLINE : PinEnterMode.NO_CVM);
            response.setHasPin(sent.getOnlinePinBlock() != null);
            response.setEmvResult(EmvTransResult.EMV_ONLINE_REQUEST);
            return response;
        }

        if (emv.getChipData() != null) {
            response.setCardData(emv.getChipData());
        }
        if (emv.getPan() != null) {
            response.setPan(emv.getPan());
        }
        response.setMaskedPan(emv.getMaskedPan());
        response.setTrack1(emv.getTrack1());
        response.setTrack2(emv.getTrack2());
        response.setTrack3(emv.getTrack3());
        response.setExpDate(emv.getExpDate());
        response.setCardHolderName(emv.getCardHolderName());
        response.setCardSerialNo(emv.getCardSerialNo());
        if (emv.getPinBlock() != null) {
            response.setPinBlock(emv.getPinBlock());
        }
        response.setEmvAppLabel(emv.getEmvAppLabel());
        response.setEmvAppName(emv.getEmvAppName());
        response.setAid(emv.getAid());
        response.setTvr(emv.getTvr());
        response.setTsi(emv.getTsi());
        response.setAtc(emv.getAtc());
        response.setArqc(emv.getArqc());
        response.setTc(emv.getTc());
        response.setIssuerName(emv.getIssuerName());
        response.setHasPin(emv.isHasPin());
        response.setPinEnterMode(emv.getPinEnterMode());
        response.setCardType(toCardType(emv.getEntryMethod(), emv.isFallback()));
        response.setEmvResult(emv.getEmvResult() != null
                ? emv.getEmvResult() : EmvTransResult.EMV_ONLINE_REQUEST);
        response.setValuesOfTagList(emv.getTagValues());
        return response;
    }

    @NonNull
    public static CardType toCardType(@Nullable EntryMethod entryMethod, boolean fallback) {
        if (fallback) {
            return CardType.FALLBACK;
        }
        if (entryMethod == null) {
            return CardType.UNKNOWN;
        }
        switch (entryMethod) {
            case CHIP:
                return CardType.INSERT;
            case CONTACTLESS:
                return CardType.CLSS;
            case MAGNETIC:
                return CardType.MAG;
            case MANUAL:
                return CardType.KEY_ENTRY;
            default:
                return CardType.UNKNOWN;
        }
    }

    /**
     * The host app's {@link CompleteTransRequest} read as the bank's answer for the 2nd GENERATE
     * AC, the way :network reads its own bank's answer ({@link HostAnswer}): the host app only
     * passes the bank's fields on, the EMV reading is ours.
     * <ul>
     *   <li>onlineAuthResult FAILED: failed (the bank didn't answer).</li>
     *   <li>onlineAuthResult DENIED: declined, never read as an approval.</li>
     *   <li>onlineAuthResult PIN_REQUIRED: {@link AuthResult#pinRequired} (Single Tap), whatever
     *       the response code.</li>
     *   <li>Otherwise the response code decides, as in {@link HostAnswer}; an empty code counts as
     *       "00" only when onlineAuthResult says APPROVED.</li>
     *   <li>ARPC and scripts: from field55 (the bank's chip data) as :network reads chipData;
     *       per tag, the separate fields when field55 doesn't carry it.</li>
     * </ul>
     */
    @NonNull
    public static AuthResult toAuthResult(@NonNull CompleteTransRequest request) {
        // TODO CRITICAL (BACKLOG C.1, 23/12): card acceptance writes the bank's tag 8A over
        //  responseCode AND onlineAuthResult. If its Tlv2Map gives 8A as hex ("3030" for "00"),
        //  an approval is read here as a decline -> AAC -> 709 -> card acceptance reverses a sale
        //  the bank approved. Check the "response Tag 8A" log line; then decide: card acceptance
        //  drops the override, or this method reads a 4-hex-digit ASCII code.
        String onlineResult = trimmed(request.getOnlineAuthResult());
        String respCode = trimmed(request.getResponseCode());
        String authCode = trimmed(request.getAuthCode());

        if (CompleteTransRequest.ONLINE_AUTH_FAILED.equals(onlineResult)) {
            SdkLog.i("7.1", "completeTransaction read as FAILED: onlineAuthResult=" + onlineResult);
            return AuthResult.failed("Online authorization timed out or failed");
        }
        if (CompleteTransRequest.ONLINE_AUTH_PIN_REQUIRED.equals(onlineResult)) {
            SdkLog.i("7.1", "completeTransaction read as PIN REQUIRED (Single Tap): responseCode="
                    + respCode);
            return AuthResult.pinRequired(respCode, "PIN required by the host");
        }

        String field55 = request.getField55();
        byte[] arpcInField55 = IssuerResponseFields.arpc(field55);
        byte[] scriptsInField55 = IssuerResponseFields.issuerScript(field55);
        byte[] arpc = arpcInField55 != null
                ? arpcInField55 : hexToBytes(request.getIssuerAuthData());
        byte[] scripts = scriptsInField55 != null
                ? scriptsInField55
                : combineScripts(request.getIssuerScript71(), request.getIssuerScript72());

        AuthResult answer;
        if (CompleteTransRequest.ONLINE_AUTH_DENIED.equals(onlineResult)) {
            String declineCode = !respCode.isEmpty() ? respCode : "05";
            answer = AuthResult.declined(declineCode, "Declined by host (" + declineCode + ")");
        } else {
            String code = respCode.isEmpty()
                    && CompleteTransRequest.ONLINE_AUTH_APPROVED.equals(onlineResult)
                    ? "00" : respCode;
            answer = HostAnswer.of(code, authCode, "Declined by host (" + code + ")", arpc,
                    scripts);
        }
        SdkLog.i("7.1", "completeTransaction read as "
                + (answer.isApproved() ? "APPROVED" : answer.isFailed() ? "FAILED" : "DECLINED")
                + " rc=" + answer.getResponseCode()
                + " (onlineAuthResult=" + onlineResult + ", responseCode=" + respCode + ")"
                + "; ARPC from " + (arpcInField55 != null ? "field55"
                        : arpc != null ? "issuerAuthData" : "nowhere")
                + ", scripts from " + (scriptsInField55 != null ? "field55"
                        : scripts != null ? "issuerScript71/72" : "nowhere")
                + (answer.isApproved() ? "" : " (a decline carries neither, as :network's)"));
        return answer;
    }

    private static String trimmed(@Nullable String value) {
        return value != null ? value.trim() : "";
    }

    @Nullable
    static byte[] combineScripts(@Nullable String script71Hex, @Nullable String script72Hex) {
        byte[] s71 = hexToBytes(script71Hex);
        byte[] s72 = hexToBytes(script72Hex);
        if (s71 == null && s72 == null) {
            return null;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (s71 != null) {
            out.write(s71, 0, s71.length);
        }
        if (s72 != null) {
            out.write(s72, 0, s72.length);
        }
        return out.size() == 0 ? null : out.toByteArray();
    }

    @Nullable
    static byte[] hexToBytes(@Nullable String hex) {
        if (hex == null) {
            return null;
        }
        String clean = hex.replace(" ", "").trim().toUpperCase(Locale.US);
        if (clean.isEmpty() || (clean.length() & 1) != 0) {
            return null;
        }
        int len = clean.length() / 2;
        byte[] out = new byte[len];
        for (int i = 0; i < len; i++) {
            int hi = Character.digit(clean.charAt(i * 2), 16);
            int lo = Character.digit(clean.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                return null;
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    public static final class InvalidAmountException extends IllegalArgumentException {
        InvalidAmountException(String message) {
            super(message);
        }
    }
}
