package com.emvenhance.core.emv;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.card.EntryMethod;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class EmvTransactionResult {

    @Nullable
    private final String pan;
    @Nullable
    private final String maskedPan;
    @Nullable
    private final String track1;
    @Nullable
    private final String track2;
    @Nullable
    private final String track3;
    @Nullable
    private final String expDate;
    @Nullable
    private final String cardHolderName;
    @Nullable
    private final String cardSerialNo;
    @Nullable
    private final String chipData;
    @Nullable
    private final String pinBlock;
    @Nullable
    private final String emvAppLabel;
    @Nullable
    private final String emvAppName;
    @Nullable
    private final String aid;
    @Nullable
    private final String tvr;
    @Nullable
    private final String tsi;
    @Nullable
    private final String atc;
    @Nullable
    private final String arqc;
    @Nullable
    private final String tc;
    @Nullable
    private final String issuerName;
    private final boolean hasPin;
    @NonNull
    private final PinEnterMode pinEnterMode;
    private final boolean fallback;
    @Nullable
    private final EmvTransResult emvResult;
    private final EntryMethod entryMethod;
    @NonNull
    private final Map<byte[], byte[]> tagValues;

    private EmvTransactionResult(Builder b) {
        this.pan = b.pan;
        this.maskedPan = b.maskedPan;
        this.track1 = b.track1;
        this.track2 = b.track2;
        this.track3 = b.track3;
        this.expDate = b.expDate;
        this.cardHolderName = b.cardHolderName;
        this.cardSerialNo = b.cardSerialNo;
        this.chipData = b.chipData;
        this.pinBlock = b.pinBlock;
        this.emvAppLabel = b.emvAppLabel;
        this.emvAppName = b.emvAppName;
        this.aid = b.aid;
        this.tvr = b.tvr;
        this.tsi = b.tsi;
        this.atc = b.atc;
        this.arqc = b.arqc;
        this.tc = b.tc;
        this.issuerName = b.issuerName;
        this.hasPin = b.hasPin;
        this.pinEnterMode = b.pinEnterMode;
        this.fallback = b.fallback;
        this.emvResult = b.emvResult;
        this.entryMethod = b.entryMethod;
        this.tagValues = b.tagValues != null
                ? Collections.unmodifiableMap(new LinkedHashMap<>(b.tagValues))
                : Collections.emptyMap();
    }

    @Nullable
    public String getPan() {
        return pan;
    }

    @Nullable
    public String getMaskedPan() {
        return maskedPan;
    }

    @Nullable
    public String getTrack1() {
        return track1;
    }

    @Nullable
    public String getTrack2() {
        return track2;
    }

    @Nullable
    public String getTrack3() {
        return track3;
    }

    @Nullable
    public String getExpDate() {
        return expDate;
    }

    @Nullable
    public String getCardHolderName() {
        return cardHolderName;
    }

    @Nullable
    public String getCardSerialNo() {
        return cardSerialNo;
    }

    @Nullable
    public String getChipData() {
        return chipData;
    }

    @Nullable
    public String getPinBlock() {
        return pinBlock;
    }

    @Nullable
    public String getEmvAppLabel() {
        return emvAppLabel;
    }

    @Nullable
    public String getEmvAppName() {
        return emvAppName;
    }

    @Nullable
    public String getAid() {
        return aid;
    }

    @Nullable
    public String getTvr() {
        return tvr;
    }

    @Nullable
    public String getTsi() {
        return tsi;
    }

    @Nullable
    public String getAtc() {
        return atc;
    }

    @Nullable
    public String getArqc() {
        return arqc;
    }

    @Nullable
    public String getTc() {
        return tc;
    }

    @Nullable
    public String getIssuerName() {
        return issuerName;
    }

    public boolean isHasPin() {
        return hasPin;
    }

    @NonNull
    public PinEnterMode getPinEnterMode() {
        return pinEnterMode;
    }

    public boolean isFallback() {
        return fallback;
    }

    @Nullable
    public EmvTransResult getEmvResult() {
        return emvResult;
    }

    public EntryMethod getEntryMethod() {
        return entryMethod;
    }

    @NonNull
    public Map<byte[], byte[]> getTagValues() {
        return tagValues;
    }

    public static final class Builder {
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
        private String chipData;
        @Nullable
        private String pinBlock;
        @Nullable
        private String emvAppLabel;
        @Nullable
        private String emvAppName;
        @Nullable
        private String aid;
        @Nullable
        private String tvr;
        @Nullable
        private String tsi;
        @Nullable
        private String atc;
        @Nullable
        private String arqc;
        @Nullable
        private String tc;
        @Nullable
        private String issuerName;
        private boolean hasPin;
        private PinEnterMode pinEnterMode = PinEnterMode.NO_CVM;
        private boolean fallback;
        @Nullable
        private EmvTransResult emvResult;
        private EntryMethod entryMethod = EntryMethod.CHIP;
        @Nullable
        private Map<byte[], byte[]> tagValues;

        public Builder pan(@Nullable String pan) {
            this.pan = pan;
            return this;
        }

        public Builder maskedPan(@Nullable String maskedPan) {
            this.maskedPan = maskedPan;
            return this;
        }

        public Builder track1(@Nullable String track1) {
            this.track1 = track1;
            return this;
        }

        public Builder track2(@Nullable String track2) {
            this.track2 = track2;
            return this;
        }

        public Builder track3(@Nullable String track3) {
            this.track3 = track3;
            return this;
        }

        public Builder expDate(@Nullable String expDate) {
            this.expDate = expDate;
            return this;
        }

        public Builder cardHolderName(@Nullable String cardHolderName) {
            this.cardHolderName = cardHolderName;
            return this;
        }

        public Builder cardSerialNo(@Nullable String cardSerialNo) {
            this.cardSerialNo = cardSerialNo;
            return this;
        }

        public Builder chipData(@Nullable String chipData) {
            this.chipData = chipData;
            return this;
        }

        public Builder pinBlock(@Nullable String pinBlock) {
            this.pinBlock = pinBlock;
            return this;
        }

        public Builder emvAppLabel(@Nullable String emvAppLabel) {
            this.emvAppLabel = emvAppLabel;
            return this;
        }

        public Builder emvAppName(@Nullable String emvAppName) {
            this.emvAppName = emvAppName;
            return this;
        }

        public Builder aid(@Nullable String aid) {
            this.aid = aid;
            return this;
        }

        public Builder tvr(@Nullable String tvr) {
            this.tvr = tvr;
            return this;
        }

        public Builder tsi(@Nullable String tsi) {
            this.tsi = tsi;
            return this;
        }

        public Builder atc(@Nullable String atc) {
            this.atc = atc;
            return this;
        }

        public Builder arqc(@Nullable String arqc) {
            this.arqc = arqc;
            return this;
        }

        public Builder tc(@Nullable String tc) {
            this.tc = tc;
            return this;
        }

        public Builder issuerName(@Nullable String issuerName) {
            this.issuerName = issuerName;
            return this;
        }

        public Builder hasPin(boolean hasPin) {
            this.hasPin = hasPin;
            return this;
        }

        public Builder pinEnterMode(@Nullable PinEnterMode pinEnterMode) {
            this.pinEnterMode = pinEnterMode != null ? pinEnterMode : PinEnterMode.NO_CVM;
            return this;
        }

        public Builder fallback(boolean fallback) {
            this.fallback = fallback;
            return this;
        }

        public Builder emvResult(@Nullable EmvTransResult emvResult) {
            this.emvResult = emvResult;
            return this;
        }

        public Builder entryMethod(EntryMethod entryMethod) {
            this.entryMethod = entryMethod;
            return this;
        }

        public Builder tagValues(@Nullable Map<byte[], byte[]> tagValues) {
            this.tagValues = tagValues;
            return this;
        }

        public EmvTransactionResult build() {
            return new EmvTransactionResult(this);
        }
    }
}
