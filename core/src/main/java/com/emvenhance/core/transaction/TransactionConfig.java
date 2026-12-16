package com.emvenhance.core.transaction;

import androidx.annotation.Nullable;
import com.emvenhance.core.card.EntryMethod;
import com.emvenhance.core.emv.EmvTransactionResult;
import java.util.Arrays;

public final class TransactionConfig {

    /** Bitmask flags matching {@code com.emvenhance.sdk.model.EntryMode}. */
    public static final int MODE_FLAG_MAGNETIC = 0x01;
    public static final int MODE_FLAG_CHIP = 0x02;
    public static final int MODE_FLAG_CONTACTLESS = 0x04;
    public static final int MODE_FLAG_MANUAL = 0x08;

    private final TransactionType type;
    private final long amountMinor;
    private final EntryMethod mode;
    /** Non-zero when the caller specified an explicit entry-mode bitmask; 0 derives from {@link #mode}. */
    private final int allowedModesMask;

    @Nullable
    private final String iccData;

    @Nullable
    private final String pan;

    @Nullable
    private final String onlinePinBlock;

    @Nullable
    private final EmvTransactionResult emvResult;

    @Nullable
    private final String referenceNumber;

    @Nullable
    private final String asyncRequestId;

    @Nullable
    private final int[] tagList;

    @Nullable
    private final Byte pinKeyIndex;

    private final boolean useAesPinBlock;

    @Nullable
    private final String currencyLanguage;

    @Nullable
    private final String currencyCountry;

    /**
     * Mastercard Single Tap: the bank asked for the PIN on a contactless sale, so this request only
     * captures the online PIN for that same sale; no card is read. A flag, not a transaction type:
     * the sale stays a sale (EasyLink's processing code "03" is mapped to this at the SDK's edge).
     */
    private final boolean pinOnly;

    public TransactionConfig(TransactionType type, long amountMinor, EntryMethod mode) {
        this(type, amountMinor, mode, 0, null, null, null, null, null, null, null, null, true, null, null, false);
    }

    private TransactionConfig(TransactionType type, long amountMinor, EntryMethod mode,
            int allowedModesMask,
            @Nullable String iccData, @Nullable String pan, @Nullable String onlinePinBlock,
            @Nullable EmvTransactionResult emvResult,
            @Nullable String referenceNumber, @Nullable String asyncRequestId,
            @Nullable int[] tagList, @Nullable Byte pinKeyIndex, boolean useAesPinBlock,
            @Nullable String currencyLanguage, @Nullable String currencyCountry,
            boolean pinOnly) {
        this.type = type;
        this.amountMinor = amountMinor;
        this.mode = mode;
        this.allowedModesMask = allowedModesMask;
        this.iccData = iccData;
        this.pan = pan;
        this.onlinePinBlock = onlinePinBlock;
        this.emvResult = emvResult;
        this.referenceNumber = referenceNumber;
        this.asyncRequestId = asyncRequestId;
        this.tagList = tagList != null ? Arrays.copyOf(tagList, tagList.length) : null;
        this.pinKeyIndex = pinKeyIndex;
        this.useAesPinBlock = useAesPinBlock;
        this.currencyLanguage = currencyLanguage;
        this.currencyCountry = currencyCountry;
        this.pinOnly = pinOnly;
    }

    public TransactionType getType() {
        return type;
    }

    public String getProcCode() {
        return type.getProcCode();
    }

    public long getAmountMinor() {
        return amountMinor;
    }

    public EntryMethod getMode() {
        return mode;
    }

    public int getAllowedModesMask() {
        return allowedModesMask;
    }

    @Nullable
    public String getIccData() {
        return iccData;
    }

    @Nullable
    public String getPan() {
        return pan;
    }

    @Nullable
    public String getOnlinePinBlock() {
        return onlinePinBlock;
    }

    @Nullable
    public EmvTransactionResult getEmvResult() {
        return emvResult;
    }

    @Nullable
    public String getReferenceNumber() {
        return referenceNumber;
    }

    @Nullable
    public String getAsyncRequestId() {
        return asyncRequestId;
    }

    @Nullable
    public int[] getTagList() {
        return tagList != null ? Arrays.copyOf(tagList, tagList.length) : null;
    }

    @Nullable
    public Byte getPinKeyIndex() {
        return pinKeyIndex;
    }

    public boolean isUseAesPinBlock() {
        return useAesPinBlock;
    }

    @Nullable
    public String getCurrencyLanguage() {
        return currencyLanguage;
    }

    @Nullable
    public String getCurrencyCountry() {
        return currencyCountry;
    }

    public boolean isContact() {
        return allowedModesMask != 0
                ? allowedModesMask == MODE_FLAG_CHIP
                : mode == EntryMethod.CHIP;
    }

    public boolean isContactless() {
        return allowedModesMask != 0
                ? allowedModesMask == MODE_FLAG_CONTACTLESS
                : mode == EntryMethod.CONTACTLESS;
    }

    public boolean isMagstripe() {
        return allowedModesMask != 0
                ? allowedModesMask == MODE_FLAG_MAGNETIC
                : mode == EntryMethod.MAGNETIC;
    }

    public boolean isManual() {
        return allowedModesMask != 0
                ? allowedModesMask == MODE_FLAG_MANUAL
                : mode == EntryMethod.MANUAL;
    }

    public boolean allowsChip() {
        return allowedModesMask != 0
                ? (allowedModesMask & MODE_FLAG_CHIP) != 0
                : (mode == EntryMethod.CHIP || mode == EntryMethod.ANY);
    }

    public boolean allowsContactless() {
        return allowedModesMask != 0
                ? (allowedModesMask & MODE_FLAG_CONTACTLESS) != 0
                : (mode == EntryMethod.CONTACTLESS || mode == EntryMethod.ANY);
    }

    public boolean allowsMagstripe() {
        return allowedModesMask != 0
                ? (allowedModesMask & MODE_FLAG_MAGNETIC) != 0
                : (mode == EntryMethod.MAGNETIC || mode == EntryMethod.ANY);
    }

    public boolean allowsManual() {
        return allowedModesMask != 0
                ? (allowedModesMask & MODE_FLAG_MANUAL) != 0
                : (mode == EntryMethod.MANUAL || mode == EntryMethod.ANY);
    }

    public TransactionConfig withMode(EntryMethod mode) {
        return new TransactionConfig(type, amountMinor, mode, 0, iccData, pan, onlinePinBlock,
                emvResult, referenceNumber, asyncRequestId, tagList, pinKeyIndex, useAesPinBlock,
                currencyLanguage, currencyCountry, pinOnly);
    }

    public TransactionConfig withAllowedModesMask(int mask) {
        return new TransactionConfig(type, amountMinor, mode, mask, iccData, pan, onlinePinBlock,
                emvResult, referenceNumber, asyncRequestId, tagList, pinKeyIndex, useAesPinBlock,
                currencyLanguage, currencyCountry, pinOnly);
    }

    public TransactionConfig withIccData(@Nullable String iccData) {
        return new TransactionConfig(type, amountMinor, mode, allowedModesMask, iccData, pan,
                onlinePinBlock, emvResult, referenceNumber, asyncRequestId, tagList, pinKeyIndex,
                useAesPinBlock, currencyLanguage, currencyCountry, pinOnly);
    }

    public TransactionConfig withPan(@Nullable String pan) {
        return new TransactionConfig(type, amountMinor, mode, allowedModesMask, iccData, pan,
                onlinePinBlock, emvResult, referenceNumber, asyncRequestId, tagList, pinKeyIndex,
                useAesPinBlock, currencyLanguage, currencyCountry, pinOnly);
    }

    public TransactionConfig withOnlinePinBlock(@Nullable String onlinePinBlock) {
        return new TransactionConfig(type, amountMinor, mode, allowedModesMask, iccData, pan,
                onlinePinBlock, emvResult, referenceNumber, asyncRequestId, tagList, pinKeyIndex,
                useAesPinBlock, currencyLanguage, currencyCountry, pinOnly);
    }

    public TransactionConfig withEmvResult(@Nullable EmvTransactionResult emvResult) {
        return new TransactionConfig(type, amountMinor, mode, allowedModesMask, iccData, pan,
                onlinePinBlock, emvResult, referenceNumber, asyncRequestId, tagList, pinKeyIndex,
                useAesPinBlock, currencyLanguage, currencyCountry, pinOnly);
    }

    public TransactionConfig withReferenceNumber(@Nullable String referenceNumber) {
        return new TransactionConfig(type, amountMinor, mode, allowedModesMask, iccData, pan,
                onlinePinBlock, emvResult, referenceNumber, asyncRequestId, tagList, pinKeyIndex,
                useAesPinBlock, currencyLanguage, currencyCountry, pinOnly);
    }

    public TransactionConfig withAsyncRequestId(@Nullable String asyncRequestId) {
        return new TransactionConfig(type, amountMinor, mode, allowedModesMask, iccData, pan,
                onlinePinBlock, emvResult, referenceNumber, asyncRequestId, tagList, pinKeyIndex,
                useAesPinBlock, currencyLanguage, currencyCountry, pinOnly);
    }

    public TransactionConfig withTagList(@Nullable int[] tagList) {
        return new TransactionConfig(type, amountMinor, mode, allowedModesMask, iccData, pan,
                onlinePinBlock, emvResult, referenceNumber, asyncRequestId, tagList, pinKeyIndex,
                useAesPinBlock, currencyLanguage, currencyCountry, pinOnly);
    }

    public TransactionConfig withPinKeyIndex(@Nullable Byte pinKeyIndex) {
        return new TransactionConfig(type, amountMinor, mode, allowedModesMask, iccData, pan,
                onlinePinBlock, emvResult, referenceNumber, asyncRequestId, tagList, pinKeyIndex,
                useAesPinBlock, currencyLanguage, currencyCountry, pinOnly);
    }

    public TransactionConfig withUseAesPinBlock(boolean useAesPinBlock) {
        return new TransactionConfig(type, amountMinor, mode, allowedModesMask, iccData, pan,
                onlinePinBlock, emvResult, referenceNumber, asyncRequestId, tagList, pinKeyIndex,
                useAesPinBlock, currencyLanguage, currencyCountry, pinOnly);
    }

    public TransactionConfig withCurrency(@Nullable String language, @Nullable String country) {
        return new TransactionConfig(type, amountMinor, mode, allowedModesMask, iccData, pan,
                onlinePinBlock, emvResult, referenceNumber, asyncRequestId, tagList, pinKeyIndex,
                useAesPinBlock, language, country, pinOnly);
    }

    public boolean isPinOnly() {
        return pinOnly;
    }

    public TransactionConfig withPinOnly(boolean pinOnly) {
        return new TransactionConfig(type, amountMinor, mode, allowedModesMask, iccData, pan,
                onlinePinBlock, emvResult, referenceNumber, asyncRequestId, tagList, pinKeyIndex,
                useAesPinBlock, currencyLanguage, currencyCountry, pinOnly);
    }
}
