package com.emvenhance.sdk.dto;

import android.os.Parcel;
import android.os.Parcelable;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.card.EntryMode;
import com.emvenhance.sdk.EmvSdkConstants;
import com.emvenhance.sdk.model.PinBlockEncryptType;
import java.util.Arrays;
import java.util.Locale;

/**
 * Request payload for starting a card transaction.
 * Mirrors EasyLink's {@code TransRequest} used by {@code momkn_card_acceptance}.
 */
public final class TransRequest implements Parcelable {

    @Nullable
    private String amount;
    @Nullable
    private String currencyLanguage;
    @Nullable
    private String currencyCountry;
    @Nullable
    private String processingCode;
    private byte entryMode = EntryMode.allCardReaders();
    @Nullable
    private int[] tagList;
    private byte pinBlockEncryptType = PinBlockEncryptType.AES.getValue();
    private byte keyIndex = EmvSdkConstants.DEFAULT_KEY_INDEX;
    @Nullable
    private String referenceNumber;

    public TransRequest() {
    }

    private TransRequest(Parcel in) {
        this.amount = in.readString();
        this.currencyLanguage = in.readString();
        this.currencyCountry = in.readString();
        this.processingCode = in.readString();
        this.entryMode = in.readByte();
        this.tagList = in.createIntArray();
        this.pinBlockEncryptType = in.readByte();
        this.keyIndex = in.readByte();
        this.referenceNumber = in.readString();
    }

    @Nullable
    public String getAmount() {
        return amount;
    }

    /** Amount in minor currency units as a numeric string (e.g. {@code "10050"} for 100.50). */
    public void setAmount(@Nullable String amount) {
        this.amount = amount;
    }

    @Nullable
    public Locale getCurrency() {
        if (currencyLanguage == null && currencyCountry == null) {
            return null;
        }
        return new Locale(
                currencyLanguage != null ? currencyLanguage : "",
                currencyCountry != null ? currencyCountry : "");
    }

    public void setCurrency(@Nullable Locale locale) {
        if (locale == null) {
            this.currencyLanguage = null;
            this.currencyCountry = null;
        } else {
            this.currencyLanguage = locale.getLanguage();
            this.currencyCountry = locale.getCountry();
        }
    }

    @Nullable
    public String getCurrencyLanguage() {
        return currencyLanguage;
    }

    @Nullable
    public String getCurrencyCountry() {
        return currencyCountry;
    }

    @Nullable
    public String getProcessingCode() {
        return processingCode;
    }

    /**
     * Processing code: {@code "00"} for sale, {@code "20"} for refund. {@code "03"} (a Single
     * Tap PIN in a transaction of its own) is refused with {@code INVALID_REQUEST}.
     */
    public void setProcessingCode(@Nullable String processingCode) {
        this.processingCode = processingCode;
    }

    public byte getEntryMode() {
        return entryMode;
    }

    /** Bitmask of {@link EntryMode#mode} flags. */
    public void setEntryMode(byte entryMode) {
        this.entryMode = entryMode;
    }

    @Nullable
    public int[] getTagList() {
        return tagList != null ? Arrays.copyOf(tagList, tagList.length) : null;
    }

    public void setTagList(@Nullable int[] tagList) {
        this.tagList = tagList != null ? Arrays.copyOf(tagList, tagList.length) : null;
    }

    public byte getPinBlockEncryptTypeValue() {
        return pinBlockEncryptType;
    }

    @NonNull
    public PinBlockEncryptType getPinBlockEncryptType() {
        return PinBlockEncryptType.fromValue(pinBlockEncryptType);
    }

    public void setPinBlockEncryptType(@NonNull PinBlockEncryptType type) {
        this.pinBlockEncryptType = type.getValue();
    }

    /**
     * EasyLink's name for {@link #setPinBlockEncryptType}, as card acceptance calls it:
     * {@code setPinBlocEncryptType(TransRequest.EPinBlockEncryptType.AES)}.
     */
    public void setPinBlocEncryptType(@NonNull EPinBlockEncryptType type) {
        setPinBlockEncryptType(type.type);
    }

    /** EasyLink's name for {@link PinBlockEncryptType}, nested in {@code TransRequest} as there. */
    public enum EPinBlockEncryptType {
        DES(PinBlockEncryptType.DES),
        AES(PinBlockEncryptType.AES);

        private final PinBlockEncryptType type;

        EPinBlockEncryptType(PinBlockEncryptType type) {
            this.type = type;
        }
    }

    public byte getKeyIndex() {
        return keyIndex;
    }

    /** PED slot index for online PIN encryption (e.g. {@code 0x01} non-RKI or {@code 0x04} RKI). */
    public void setKeyIndex(byte keyIndex) {
        this.keyIndex = keyIndex;
    }

    @Nullable
    public String getReferenceNumber() {
        return referenceNumber;
    }

    public void setReferenceNumber(@Nullable String referenceNumber) {
        this.referenceNumber = referenceNumber;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        dest.writeString(amount);
        dest.writeString(currencyLanguage);
        dest.writeString(currencyCountry);
        dest.writeString(processingCode);
        dest.writeByte(entryMode);
        dest.writeIntArray(tagList);
        dest.writeByte(pinBlockEncryptType);
        dest.writeByte(keyIndex);
        dest.writeString(referenceNumber);
    }

    public static final Creator<TransRequest> CREATOR = new Creator<TransRequest>() {
        @Override
        public TransRequest createFromParcel(Parcel in) {
            return new TransRequest(in);
        }

        @Override
        public TransRequest[] newArray(int size) {
            return new TransRequest[size];
        }
    };
}
