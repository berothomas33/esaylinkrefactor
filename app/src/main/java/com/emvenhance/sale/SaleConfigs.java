package com.emvenhance.sale;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.card.EntryMethod;
import com.emvenhance.core.emv.EmvTransactionResult;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.sdk.EmvSdkConstants;
import com.emvenhance.sdk.dto.TransResponse;
import com.emvenhance.sdk.model.CardType;
import com.emvenhance.sdk.model.EntryMode;
import com.emvenhance.sdk.model.PinBlockEncryptType;
import com.emvenhance.sdk.dto.TransRequest;
import java.util.Locale;

/**
 * Translations between the EMV SDK's DTOs and what :network's sale call takes.
 *
 * <p>The acceptance app builds its sale request from the SDK's {@link TransResponse} with its own
 * models; the demo does the same into a {@link TransactionConfig}, the input of
 * {@link com.emvenhance.network.SaleCommunicationBehavior}.
 */
final class SaleConfigs {

    /** The tags the acceptance app asks the SDK to put in field 55 (PaxUtils). */
    static final int[] FIELD_55_TAGS = {0x5F2A, 0x5F34, 0x82, 0x84, 0x95, 0x9A, 0x9C, 0x9F02,
            0x9F03, 0x9F09, 0x9F10, 0x9F1A, 0x9F26, 0x9F27, 0x9F33, 0x9F34, 0x9F35, 0x9F36,
            0x9F37, 0x9F41, 0x9F42, 0x9F53, 0x9F1E, 0x9F63, 0x9F21, 0x9F66};

    private SaleConfigs() {
    }

    /** The card request, as the acceptance app builds it: all readers, AES PIN block, RKI TPK slot. */
    @NonNull
    static TransRequest cardRequest(TransactionType type, long amountMinor,
            @Nullable String referenceNumber) {
        TransRequest request = new TransRequest();
        request.setAmount(String.valueOf(amountMinor));
        request.setCurrency(new Locale("en", "EG"));
        request.setProcessingCode(processingCode(type));
        request.setEntryMode(EntryMode.allCardReaders());
        request.setTagList(FIELD_55_TAGS);
        request.setPinBlockEncryptType(PinBlockEncryptType.AES);
        request.setKeyIndex(EmvSdkConstants.RKI_TPK_KEY_INDEX);
        request.setReferenceNumber(referenceNumber);
        return request;
    }

    /** Mastercard Single Tap: the same amount again, contactless, to capture the online PIN. */
    @NonNull
    static TransRequest singleTapPinRequest(long amountMinor) {
        TransRequest request = new TransRequest();
        request.setAmount(String.valueOf(amountMinor));
        request.setCurrency(new Locale("en", "EG"));
        request.setProcessingCode(EmvSdkConstants.PROC_CODE_SINGLE_TAP_PIN);
        request.setEntryMode(EntryMode.CLSS.mode);
        request.setPinBlockEncryptType(PinBlockEncryptType.AES);
        request.setKeyIndex(EmvSdkConstants.RKI_TPK_KEY_INDEX);
        return request;
    }

    static String processingCode(TransactionType type) {
        switch (type) {
            case REFUND:
                return EmvSdkConstants.PROC_CODE_REFUND;
            case CASH_IN:
                return "01";
            default:
                return EmvSdkConstants.PROC_CODE_SALE;
        }
    }

    /** What the bank gets for this card read: field 55, PAN, PIN block and the card's details. */
    @NonNull
    static TransactionConfig toSaleConfig(TransactionType type, long amountMinor,
            @Nullable String referenceNumber, String asyncRequestId, TransResponse card) {
        EntryMethod entryMethod = entryMethodOf(card.getCardType());
        EmvTransactionResult emv = new EmvTransactionResult.Builder()
                .pan(card.getPan())
                .maskedPan(card.getMaskedPan())
                .track1(card.getTrack1())
                .track2(card.getTrack2())
                .track3(card.getTrack3())
                .expDate(card.getExpDate())
                .cardHolderName(card.getCardHolderName())
                .cardSerialNo(card.getCardSerialNo())
                .chipData(card.getCardData())
                .pinBlock(card.getPinBlock())
                .emvAppLabel(card.getEmvAppLabel())
                .emvAppName(card.getEmvAppName())
                .aid(card.getAid())
                .tvr(card.getTvr())
                .tsi(card.getTsi())
                .atc(card.getAtc())
                .arqc(card.getArqc())
                .tc(card.getTc())
                .issuerName(card.getIssuerName())
                .hasPin(card.isHasPin())
                .pinEnterMode(card.getPinEnterMode() != null
                        ? card.getPinEnterMode().getIndex() : EmvTransactionResult.CVM_NO_CVM)
                .fallback(card.getCardType() == CardType.FALLBACK)
                .entryMethod(entryMethod)
                .tagValues(card.getValuesOfTagList())
                .build();
        return new TransactionConfig(type, amountMinor, entryMethod)
                .withIccData(card.getCardData())
                .withPan(card.getPan())
                .withOnlinePinBlock(card.getPinBlock())
                .withEmvResult(emv)
                .withReferenceNumber(referenceNumber)
                .withAsyncRequestId(asyncRequestId);
    }

    static EntryMethod entryMethodOf(@Nullable CardType cardType) {
        if (cardType == null) {
            return EntryMethod.CHIP;
        }
        switch (cardType) {
            case CLSS:
                return EntryMethod.CONTACTLESS;
            case MAG:
            case FALLBACK:
                return EntryMethod.MAGNETIC;
            case KEY_ENTRY:
                return EntryMethod.MANUAL;
            case INSERT:
            default:
                return EntryMethod.CHIP;
        }
    }
}
