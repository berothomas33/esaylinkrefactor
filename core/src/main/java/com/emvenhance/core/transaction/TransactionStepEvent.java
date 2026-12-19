package com.emvenhance.core.transaction;

import androidx.annotation.Nullable;
import com.emvenhance.core.util.EasyLog;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public final class TransactionStepEvent {

    public static final String KEY_PAN              = "pan";
    public static final String KEY_ISSUER_NAME      = "issuerName";
    public static final String KEY_CARDHOLDER_NAME  = "cardHolderName";
    public static final String KEY_MODE             = "mode";
    public static final String KEY_RESULT           = "result";
    public static final String KEY_ERROR            = "error";
    public static final String KEY_ONLINE_PIN       = "onlinePin";
    public static final String KEY_PIN_BYPASS       = "pinBypassAllowed";
    public static final String KEY_PIN_TRIES_LEFT   = "pinTriesLeft";
    public static final String KEY_TVR              = "tvr";
    public static final String KEY_TAC_DENIAL       = "tacDenial";
    public static final String KEY_IAC_DENIAL       = "iacDenial";
    public static final String KEY_ICC_DATA         = "iccData";
    /** Outcome steps: TSI (9B), ATC (9F36), the card's last cryptogram (9F26) and its CID (9F27). */
    public static final String KEY_TSI              = "tsi";
    public static final String KEY_ATC              = "atc";
    public static final String KEY_CRYPTOGRAM       = "cryptogram";
    public static final String KEY_CID              = "cid";
    public static final String KEY_RETRY_PROMPT     = "retryPrompt";
    public static final String KEY_REQUEST_ID       = "asyncRequestId";
    public static final String KEY_CLOSED_OK        = "closedOk";

    private final TransactionStep step;
    private final String message;
    private final Map<String, Object> data;

    private TransactionStepEvent(TransactionStep step, @Nullable String message,
            Map<String, Object> data) {
        this.step = step;
        this.message = message;
        this.data = Collections.unmodifiableMap(data);
    }

    public static TransactionStepEvent idle() {
        return new TransactionStepEvent(TransactionStep.IDLE, null, Collections.emptyMap());
    }

    public static TransactionStepEvent of(TransactionStep step) {
        return new TransactionStepEvent(step, step.getLabel(), Collections.emptyMap());
    }

    public static TransactionStepEvent of(TransactionStep step, @Nullable String message) {
        return new TransactionStepEvent(step, message, Collections.emptyMap());
    }

    public static TransactionStepEvent of(TransactionStep step, @Nullable String message,
            Map<String, Object> data) {
        return new TransactionStepEvent(step, message, new HashMap<>(data));
    }

    public static Builder builder(TransactionStep step) {
        return new Builder(step);
    }

    public static final class Builder {
        private final TransactionStep step;
        private String message;
        private final Map<String, Object> data = new HashMap<>();

        private Builder(TransactionStep step) {
            this.step = step;
            this.message = step.getLabel();
        }

        public Builder message(String message) {
            this.message = message;
            return this;
        }

        public Builder put(String key, Object value) {
            data.put(key, value);
            return this;
        }

        public TransactionStepEvent build() {
            return new TransactionStepEvent(step, message, data);
        }
    }

    public TransactionStep getStep() {
        return step;
    }

    @Nullable
    public String getMessage() {
        return message;
    }

    public Map<String, Object> getData() {
        return data;
    }

    @SuppressWarnings("unchecked")
    @Nullable
    public <T> T get(String key) {
        return (T) data.get(key);
    }

    public String getString(String key) {
        Object v = data.get(key);
        return v != null ? v.toString() : "—";
    }

    /**
     * This step for the always-on log: the PAN masked, the cardholder name left out, the ICC data
     * as its length. Never {@link #toString()}, which carries them in clear.
     */
    public String toLogString() {
        StringBuilder sb = new StringBuilder(step.name());
        if (message != null && !message.equals(step.getLabel())) {
            sb.append(": ").append(message);
        }
        for (Map.Entry<String, Object> e : data.entrySet()) {
            String key = e.getKey();
            Object value = e.getValue();
            String shown;
            if (KEY_PAN.equals(key)) {
                shown = EasyLog.pan(value != null ? value.toString() : null);
            } else if (KEY_ICC_DATA.equals(key)) {
                shown = EasyLog.len(value != null ? value.toString() : null);
            } else if (KEY_CARDHOLDER_NAME.equals(key)) {
                shown = value != null && !value.toString().trim().isEmpty() ? "<set>" : "-";
            } else {
                shown = String.valueOf(value);
            }
            sb.append(' ').append(key).append('=').append(shown);
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return step + (message != null ? ": " + message : "")
                + (data.isEmpty() ? "" : " " + data);
    }
}
