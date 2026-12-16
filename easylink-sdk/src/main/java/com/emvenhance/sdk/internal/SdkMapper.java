package com.emvenhance.sdk.internal;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.card.EntryMethod;
import com.emvenhance.core.emv.EmvTransactionResult;
import com.emvenhance.core.host.AuthResult;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.sdk.EmvSdkConstants;
import com.emvenhance.sdk.dto.CompleteTransRequest;
import com.emvenhance.sdk.dto.TransRequest;
import com.emvenhance.sdk.dto.TransResponse;
import com.emvenhance.sdk.model.CardType;
import com.emvenhance.sdk.model.EmvTransResult;
import com.emvenhance.sdk.model.PinBlockEncryptType;
import com.emvenhance.sdk.model.PinEnterMode;
import com.emvenhance.sdk.model.ResultCode;
import java.io.ByteArrayOutputStream;
import java.util.Locale;

/**
 * Pure translation layer between the public API DTOs ({@code com.emvenhance.sdk.dto}) and
 * {@code :core} domain objects.
 *
 * <p>EasyLink's processing codes stop here. Core knows SALE / CASH_IN / REFUND only: Mastercard
 * Single Tap ("03") is a sale with {@link TransactionConfig#withPinOnly(boolean)} set, not a type
 * of its own.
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

        TransactionType type = toTransactionType(request.getProcessingCode());
        int mask = request.getEntryMode() & 0xFF;
        TransactionConfig config = new TransactionConfig(type, amountMinor, EntryMethod.ANY)
                .withPinOnly(isSingleTap(request.getProcessingCode()));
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

    /** Single Tap ("03") is a sale: the PIN-only part is {@link #isSingleTap(String)}. */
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

    /** EasyLink's processing code "03": Mastercard Single Tap, the second (PIN-only) tap. */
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
        response.setPinEnterMode(PinEnterMode.fromIndex(emv.getPinEnterMode()));
        response.setCardType(toCardType(emv.getEntryMethod(), emv.isFallback()));
        response.setEmvResult(toEmvTransResult(emv.getEmvOutcome()));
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

    @NonNull
    public static EmvTransResult toEmvTransResult(
            @Nullable EmvTransactionResult.EmvOutcome outcome) {
        if (outcome == null) {
            return EmvTransResult.EMV_ONLINE_REQUEST;
        }
        switch (outcome) {
            case ONLINE_APPROVED:
                return EmvTransResult.ONLINE_APPROVED;
            case ONLINE_DENIED:
                return EmvTransResult.ONLINE_DENIED;
            case OFFLINE_APPROVED:
                return EmvTransResult.OFFLINE_APPROVED;
            case OFFLINE_DENIED:
                return EmvTransResult.OFFLINE_DENIED;
            case ABORT_TERMINATED:
                return EmvTransResult.ABORT_TERMINATED;
            case EMV_ONLINE_REQUEST:
            default:
                return EmvTransResult.EMV_ONLINE_REQUEST;
        }
    }

    /**
     * Converts {@link CompleteTransRequest} (including separate tag 71 and tag 72 issuer scripts)
     * into {@link AuthResult} for 2nd GENERATE AC and issuer script execution.
     */
    @NonNull
    public static AuthResult toAuthResult(@NonNull CompleteTransRequest request) {
        String onlineResult = request.getOnlineAuthResult() != null
                ? request.getOnlineAuthResult().trim() : "";
        String respCode = request.getResponseCode() != null
                ? request.getResponseCode().trim() : "";
        String authCode = request.getAuthCode() != null ? request.getAuthCode().trim() : "";

        if (CompleteTransRequest.ONLINE_AUTH_FAILED.equals(onlineResult)) {
            return AuthResult.failed("Online authorization timed out or failed");
        }

        byte[] arpc = hexToBytes(request.getIssuerAuthData());
        byte[] scripts = combineScripts(request.getIssuerScript71(), request.getIssuerScript72());

        boolean approved = CompleteTransRequest.ONLINE_AUTH_APPROVED.equals(onlineResult)
                || (onlineResult.isEmpty() && "00".equals(respCode));
        if (approved) {
            String effectiveRespCode = respCode.isEmpty() ? "00" : respCode;
            return AuthResult.approved(authCode, effectiveRespCode, arpc, scripts);
        }

        String declineCode = !respCode.isEmpty() ? respCode : "05";
        return AuthResult.declined(declineCode, "Declined by host (" + declineCode + ")");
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
