package com.emvenhance.sdk.internal;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.card.EntryMethod;
import com.emvenhance.core.emv.BerTlv;
import com.emvenhance.core.emv.EmvTransResult;
import com.emvenhance.core.emv.EmvTransactionResult;
import com.emvenhance.core.emv.IssuerResponseFields;
import com.emvenhance.core.emv.PinEnterMode;
import com.emvenhance.core.host.AuthResult;
import com.emvenhance.core.host.HostAnswer;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.sdk.EmvSdkConstants;
import com.emvenhance.sdk.dto.CompleteTransRequest;
import com.emvenhance.sdk.dto.TransRequest;
import com.emvenhance.sdk.dto.TransResponse;
import com.emvenhance.sdk.model.CardType;
import com.emvenhance.sdk.model.PinBlockEncryptType;
import com.emvenhance.sdk.model.ResultCode;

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
     * The host app's {@link CompleteTransRequest} read as the bank's answer, in this order:
     * onlineAuthResult "2" failed, "3" PIN required (Single Tap), "1" declined ("05" when no
     * code); anything else: the response code decides, as for :network's bank
     * ({@link HostAnswer}), an empty code counting as "00" only with "00". The ARPC and the
     * scripts: from field55 when it has them, else from the separate fields.
     */
    @NonNull
    public static AuthResult toAuthResult(@NonNull CompleteTransRequest request) {
        // TODO CRITICAL (BACKLOG C.1, 23/12): card acceptance writes the bank's tag 8A over
        //  responseCode AND onlineAuthResult. If its Tlv2Map gives 8A as hex ("3030" for "00"),
        //  an approval is read here as a decline -> AAC -> 709 -> card acceptance reverses a sale
        //  the bank approved. Check the "response Tag 8A" log line; then decide: card acceptance
        //  drops the override, or this method reads a 4-hex-digit ASCII code.
        String result = trimmed(request.getOnlineAuthResult());
        String code = trimmed(request.getResponseCode());
        if (CompleteTransRequest.ONLINE_AUTH_FAILED.equals(result)) {
            return AuthResult.failed("Online authorization timed out or failed");
        }
        if (CompleteTransRequest.ONLINE_AUTH_PIN_REQUIRED.equals(result)) {
            return AuthResult.pinRequired(code, "PIN required by the host");
        }
        if (CompleteTransRequest.ONLINE_AUTH_DENIED.equals(result)) {
            code = code.isEmpty() ? "05" : code;
            return AuthResult.declined(code, "Declined by host (" + code + ")");
        }
        if (code.isEmpty() && CompleteTransRequest.ONLINE_AUTH_APPROVED.equals(result)) {
            code = "00";
        }
        String field55 = request.getField55();
        byte[] arpc = IssuerResponseFields.arpc(field55);
        byte[] scripts = IssuerResponseFields.issuerScript(field55);
        if (arpc == null) {
            arpc = BerTlv.hexToBytes(request.getIssuerAuthData());
        }
        if (scripts == null) {
            scripts = IssuerResponseFields.issuerScript(
                    BerTlv.hexToBytes(request.getIssuerScript71()),
                    BerTlv.hexToBytes(request.getIssuerScript72()));
        }
        return HostAnswer.of(code, trimmed(request.getAuthCode()),
                "Declined by host (" + code + ")", arpc, scripts);
    }

    private static String trimmed(@Nullable String value) {
        return value != null ? value.trim() : "";
    }

    public static final class InvalidAmountException extends IllegalArgumentException {
        InvalidAmountException(String message) {
            super(message);
        }
    }
}
