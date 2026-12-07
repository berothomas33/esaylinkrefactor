package com.emvenhance.sdk.dto;

import android.os.Parcel;
import android.os.Parcelable;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.sdk.model.CardType;
import com.emvenhance.sdk.model.EmvTransResult;
import com.emvenhance.sdk.model.PinEnterMode;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Transaction response returned by {@code startTransaction} and {@code completeTransaction}.
 * Carries all EMV/cardholder fields consumed by {@code momkn_card_acceptance}.
 */
public final class TransResponse extends BaseResponse {

    @Nullable
    private String cardData;
    @Nullable
    private String pan;
    @Nullable
    private String maskedPan;
    @Nullable
    private String track1;
    @Nullable
    private String track2;
    @Nullable
    private String track3;
    @Nullable
    private String expDate;
    @Nullable
    private String cardHolderName;
    @Nullable
    private String cardSerialNo;
    @Nullable
    private String pinBlock;
    @Nullable
    private PinEnterMode pinEnterMode;
    @Nullable
    private CardType cardType;
    @Nullable
    private String emvAppLabel;
    @Nullable
    private String emvAppName;
    @Nullable
    private String tvr;
    @Nullable
    private String tsi;
    @Nullable
    private String atc;
    @Nullable
    private String arqc;
    @Nullable
    private String aid;
    @Nullable
    private String tc;
    private boolean hasPin;
    @Nullable
    private EmvTransResult emvResult;
    @Nullable
    private String issuerName;
    @Nullable
    private String ksn;
    @NonNull
    private Map<byte[], byte[]> valuesOfTagList = new LinkedHashMap<>();

    public TransResponse() {
    }

    private TransResponse(Parcel in) {
        super(in);
        this.cardData = in.readString();
        this.pan = in.readString();
        this.maskedPan = in.readString();
        this.track1 = in.readString();
        this.track2 = in.readString();
        this.track3 = in.readString();
        this.expDate = in.readString();
        this.cardHolderName = in.readString();
        this.cardSerialNo = in.readString();
        this.pinBlock = in.readString();

        if (in.readByte() != 0) {
            this.pinEnterMode = PinEnterMode.fromIndex(in.readByte());
        }
        if (in.readByte() != 0) {
            this.cardType = CardType.fromId(in.readByte());
        }

        this.emvAppLabel = in.readString();
        this.emvAppName = in.readString();
        this.tvr = in.readString();
        this.tsi = in.readString();
        this.atc = in.readString();
        this.arqc = in.readString();
        this.aid = in.readString();
        this.tc = in.readString();
        this.hasPin = in.readByte() != 0;

        String emvResultName = in.readString();
        if (emvResultName != null) {
            try {
                this.emvResult = EmvTransResult.valueOf(emvResultName);
            } catch (IllegalArgumentException ignored) {
                this.emvResult = null;
            }
        }

        this.issuerName = in.readString();
        this.ksn = in.readString();

        int tagCount = in.readInt();
        this.valuesOfTagList = new LinkedHashMap<>(Math.max(tagCount, 0));
        for (int i = 0; i < tagCount; i++) {
            byte[] tagKey = in.createByteArray();
            byte[] tagVal = in.createByteArray();
            if (tagKey != null) {
                this.valuesOfTagList.put(tagKey, tagVal);
            }
        }
    }

    @Nullable
    public String getCardData() {
        return cardData;
    }

    public void setCardData(@Nullable String cardData) {
        this.cardData = cardData;
    }

    @Nullable
    public String getPan() {
        return pan;
    }

    public void setPan(@Nullable String pan) {
        this.pan = pan;
    }

    @Nullable
    public String getMaskedPan() {
        return maskedPan;
    }

    public void setMaskedPan(@Nullable String maskedPan) {
        this.maskedPan = maskedPan;
    }

    @Nullable
    public String getTrack1() {
        return track1;
    }

    public void setTrack1(@Nullable String track1) {
        this.track1 = track1;
    }

    @Nullable
    public String getTrack2() {
        return track2;
    }

    public void setTrack2(@Nullable String track2) {
        this.track2 = track2;
    }

    @Nullable
    public String getTrack3() {
        return track3;
    }

    public void setTrack3(@Nullable String track3) {
        this.track3 = track3;
    }

    @Nullable
    public String getExpDate() {
        return expDate;
    }

    public void setExpDate(@Nullable String expDate) {
        this.expDate = expDate;
    }

    @Nullable
    public String getCardHolderName() {
        return cardHolderName;
    }

    public void setCardHolderName(@Nullable String cardHolderName) {
        this.cardHolderName = cardHolderName;
    }

    @Nullable
    public String getCardSerialNo() {
        return cardSerialNo;
    }

    public void setCardSerialNo(@Nullable String cardSerialNo) {
        this.cardSerialNo = cardSerialNo;
    }

    @Nullable
    public String getPinBlock() {
        return pinBlock;
    }

    public void setPinBlock(@Nullable String pinBlock) {
        this.pinBlock = pinBlock;
    }

    @Nullable
    public PinEnterMode getPinEnterMode() {
        return pinEnterMode;
    }

    public void setPinEnterMode(@Nullable PinEnterMode pinEnterMode) {
        this.pinEnterMode = pinEnterMode;
    }

    @Nullable
    public CardType getCardType() {
        return cardType;
    }

    public void setCardType(@Nullable CardType cardType) {
        this.cardType = cardType;
    }

    @Nullable
    public String getEmvAppLabel() {
        return emvAppLabel;
    }

    public void setEmvAppLabel(@Nullable String emvAppLabel) {
        this.emvAppLabel = emvAppLabel;
    }

    @Nullable
    public String getEmvAppName() {
        return emvAppName;
    }

    public void setEmvAppName(@Nullable String emvAppName) {
        this.emvAppName = emvAppName;
    }

    @Nullable
    public String getTvr() {
        return tvr;
    }

    public void setTvr(@Nullable String tvr) {
        this.tvr = tvr;
    }

    @Nullable
    public String getTsi() {
        return tsi;
    }

    public void setTsi(@Nullable String tsi) {
        this.tsi = tsi;
    }

    @Nullable
    public String getAtc() {
        return atc;
    }

    public void setAtc(@Nullable String atc) {
        this.atc = atc;
    }

    @Nullable
    public String getArqc() {
        return arqc;
    }

    public void setArqc(@Nullable String arqc) {
        this.arqc = arqc;
    }

    @Nullable
    public String getAid() {
        return aid;
    }

    public void setAid(@Nullable String aid) {
        this.aid = aid;
    }

    @Nullable
    public String getTc() {
        return tc;
    }

    public void setTc(@Nullable String tc) {
        this.tc = tc;
    }

    public boolean isHasPin() {
        return hasPin;
    }

    public void setHasPin(boolean hasPin) {
        this.hasPin = hasPin;
    }

    @Nullable
    public EmvTransResult getEmvResult() {
        return emvResult;
    }

    public void setEmvResult(@Nullable EmvTransResult emvResult) {
        this.emvResult = emvResult;
    }

    @Nullable
    public String getIssuerName() {
        return issuerName;
    }

    public void setIssuerName(@Nullable String issuerName) {
        this.issuerName = issuerName;
    }

    @Nullable
    public String getKsn() {
        return ksn;
    }

    public void setKsn(@Nullable String ksn) {
        this.ksn = ksn;
    }

    @NonNull
    public Map<byte[], byte[]> getValuesOfTagList() {
        return valuesOfTagList;
    }

    public void setValuesOfTagList(@Nullable Map<byte[], byte[]> valuesOfTagList) {
        this.valuesOfTagList = valuesOfTagList != null
                ? new LinkedHashMap<>(valuesOfTagList)
                : new LinkedHashMap<>();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        super.writeToParcel(dest, flags);
        dest.writeString(cardData);
        dest.writeString(pan);
        dest.writeString(maskedPan);
        dest.writeString(track1);
        dest.writeString(track2);
        dest.writeString(track3);
        dest.writeString(expDate);
        dest.writeString(cardHolderName);
        dest.writeString(cardSerialNo);
        dest.writeString(pinBlock);

        if (pinEnterMode != null) {
            dest.writeByte((byte) 1);
            dest.writeByte(pinEnterMode.getIndex());
        } else {
            dest.writeByte((byte) 0);
        }

        if (cardType != null) {
            dest.writeByte((byte) 1);
            dest.writeByte(cardType.getId());
        } else {
            dest.writeByte((byte) 0);
        }

        dest.writeString(emvAppLabel);
        dest.writeString(emvAppName);
        dest.writeString(tvr);
        dest.writeString(tsi);
        dest.writeString(atc);
        dest.writeString(arqc);
        dest.writeString(aid);
        dest.writeString(tc);
        dest.writeByte((byte) (hasPin ? 1 : 0));
        dest.writeString(emvResult != null ? emvResult.name() : null);
        dest.writeString(issuerName);
        dest.writeString(ksn);

        dest.writeInt(valuesOfTagList.size());
        for (Map.Entry<byte[], byte[]> entry : valuesOfTagList.entrySet()) {
            dest.writeByteArray(entry.getKey());
            dest.writeByteArray(entry.getValue());
        }
    }

    public static final Creator<TransResponse> CREATOR = new Creator<TransResponse>() {
        @Override
        public TransResponse createFromParcel(Parcel in) {
            return new TransResponse(in);
        }

        @Override
        public TransResponse[] newArray(int size) {
            return new TransResponse[size];
        }
    };
}
