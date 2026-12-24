package com.emvenhance.sdk.internal;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.emv.EmvTransResult;
import com.emvenhance.core.host.AuthResult;
import com.emvenhance.core.host.CommunicationBehavior;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionStep;
import com.emvenhance.core.transaction.TransactionStepEvent;
import com.emvenhance.core.util.EasyLog;
import com.emvenhance.sdk.SdkLog;
import com.emvenhance.sdk.dto.BaseResponse;
import com.emvenhance.sdk.dto.CompleteTransRequest;
import com.emvenhance.sdk.dto.TransResponse;
import com.emvenhance.sdk.model.CardType;
import com.emvenhance.sdk.model.ResultCode;
import io.reactivex.rxjava3.core.Single;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The {@link CommunicationBehavior} of one SDK transaction: core's
 * {@link com.emvenhance.core.terminal.PosTerminal} "talks to the bank" through it, and it hands
 * the card data to the host app ({@code momkn_card_acceptance}), which talks to the bank itself:
 *
 * <ul>
 *   <li><b>Chip ({@code INSERT}) and contactless ({@code CLSS}):</b> delivers
 *       {@code startTransaction}'s {@link TransResponse} at {@code ONLINE_AUTHORIZATION} and pauses
 *       until {@link #complete} provides the host's {@link CompleteTransRequest} (the bank's
 *       answer; for a chip, the 2nd GAC + issuer scripts), or until timeout / cancel.</li>
 *   <li><b>Single Tap ({@code CLSS}):</b> when that answer is "PIN required"
 *       ({@link CompleteTransRequest#ONLINE_AUTH_PIN_REQUIRED}), the kernel takes the PIN and sends
 *       the same sale again. Its {@link TransResponse}, now with the PIN block, is the answer to
 *       that {@code completeTransaction}, and the bridge pauses again for the final one.</li>
 *   <li><b>Magstripe ({@code MAG}, {@code FALLBACK}) / manual ({@code KEY_ENTRY}):</b> delivers
 *       {@code startTransaction}'s {@link TransResponse} and returns at once
 *       ({@link AuthResult#handedToHost}: "00" for the kernel, not a bank approval), without
 *       waiting for {@code completeTransaction}.</li>
 * </ul>
 */
public final class HostBridge implements CommunicationBehavior {

    public static final long DEFAULT_COMPLETE_TIMEOUT_MS = 85_000L;

    public interface Callbacks {
        void onStep(@NonNull String step, @Nullable String message);

        void onStartSuccess(@NonNull TransResponse response);

        void onStartFailure(@NonNull BaseResponse error);

        void onUiDismiss();
    }

    public interface CompleteCallbacks {
        void onCompleteSuccess(@NonNull TransResponse response);

        void onCompleteFailure(@NonNull BaseResponse error);
    }

    private final Callbacks callbacks;
    private final long completeTimeoutMs;

    private final AtomicBoolean startDelivered = new AtomicBoolean(false);
    private final AtomicBoolean completeDelivered = new AtomicBoolean(false);
    /** The open wait for completeTransaction; null when nothing waits. complete() takes it once. */
    private final AtomicReference<Completion> waiting = new AtomicReference<>();
    /** The last wait, answered or not: read by Single Tap's resend and by the end. */
    @Nullable
    private volatile Completion last;
    /** The card's APPROVED / DECLINED step: what the kernel holds after the 2nd GENERATE AC. */
    private final AtomicReference<TransactionStepEvent> outcomeEvent = new AtomicReference<>();

    private volatile boolean approvedByTerminal;
    @Nullable
    private volatile String declineReason;

    /** One wait for completeTransaction: a new one each time (a Single Tap waits twice). */
    private static final class Completion {
        final CountDownLatch done = new CountDownLatch(1);
        /** The card data this wait sent; the end copies it into the host app's answer. */
        final TransResponse response;
        @Nullable
        volatile AuthResult answer;
        @Nullable
        volatile CompleteCallbacks callbacks;

        Completion(TransResponse response) {
            this.response = response;
        }
    }

    public HostBridge(@NonNull Callbacks callbacks) {
        this(callbacks, DEFAULT_COMPLETE_TIMEOUT_MS);
    }

    public HostBridge(@NonNull Callbacks callbacks, long completeTimeoutMs) {
        this.callbacks = callbacks;
        this.completeTimeoutMs = completeTimeoutMs;
    }

    @Override
    public Single<AuthResult> connectToHost(TransactionConfig config) {
        return Single.fromCallable(() -> {
            TransResponse response = SdkMapper.toTransResponse(config);
            CompleteCallbacks askedForPin = askedForPin();   // non-null only on Single Tap's resend
            if (askedForPin != null) {
                return singleTapResend(response, askedForPin);
            }
            return firstSend(response);
        });
    }

    /** The card data goes to startTransaction's onSuccess; chip and tap then wait for the bank. */
    private AuthResult firstSend(TransResponse response) {
        // Opened before the card data goes out: the host app may answer at once.
        Completion completion = waitsForBank(response.getCardType()) ? openWait(response) : null;
        logCardData(response);
        deliverStartSuccess(response);
        return completion != null ? awaitAnswer(completion, response.getCardType())
                : handedToHost(response.getCardType());
    }

    /**
     * Single Tap: the bank asked for the PIN, so the same sale again, now with the PIN, goes to
     * the completeTransaction that asked. Whatever the card type, it waits for the final answer.
     */
    private AuthResult singleTapResend(TransResponse response, CompleteCallbacks askedForPin) {
        Completion completion = openWait(response);   // before the card data goes out, as above
        logCardData(response);
        SdkLog.i("5.1", "Single Tap: the sale again with the PIN, as the answer to the"
                + " completeTransaction that asked for it");
        response.setEmvResult(EmvTransResult.EMV_ONLINE_REQUEST);
        askedForPin.onCompleteSuccess(response);
        return awaitAnswer(completion, response.getCardType());
    }

    /** Magstripe / manual: no kernel waits for the bank. Not a bank approval. */
    private static AuthResult handedToHost(@Nullable CardType type) {
        SdkLog.i("7.4", type + ": no completeTransaction expected, the terminal is released now;"
                + " the card's APPROVED is the terminal's, the bank's answer is the host app's");
        return AuthResult.handedToHost(
                "Card data handed to the host app; the bank's answer is the host app's");
    }

    /** complete(), a cancel or the limit, whichever comes first; then nothing waits. */
    private AuthResult awaitAnswer(Completion completion, @Nullable CardType type) {
        SdkLog.i("6.0", type + ": waiting up to " + completeTimeoutMs
                + " ms for the host app's bank answer (completeTransaction)");
        long waitStart = System.currentTimeMillis();
        try {
            boolean answered = completion.done.await(completeTimeoutMs, TimeUnit.MILLISECONDS);
            waiting.compareAndSet(completion, null);
            if (!answered) {
                SdkLog.w("7.2", "no completeTransaction after " + completeTimeoutMs
                        + " ms: the card gets 'online failed'");
                return AuthResult.failed("Timed out waiting for completeTransaction");
            }
        } catch (InterruptedException e) {
            waiting.compareAndSet(completion, null);
            Thread.currentThread().interrupt();
            SdkLog.w("7.2", "interrupted while waiting for completeTransaction");
            return AuthResult.failed("Interrupted while waiting for completeTransaction");
        }
        AuthResult answer = completion.answer;   // set before countDown, by complete() or a cancel
        SdkLog.i("7.2", "bank answer reached the card after "
                + (System.currentTimeMillis() - waitStart) + " ms: approved=" + answer.isApproved()
                + " rc=" + answer.getResponseCode()
                + (answer.isPinRequired() ? " PIN required (Single Tap)" : ""));
        return answer;
    }

    private static void logCardData(TransResponse response) {
        SdkLog.i("5.1", "card data for the host app: cardType=" + response.getCardType()
                + " pan=" + EasyLog.pan(response.getPan())
                + " expDate=" + EasyLog.has(response.getExpDate())
                + " track2=" + EasyLog.has(response.getTrack2())
                + " field55=" + EasyLog.len(response.getCardData())
                + " tags=" + (response.getValuesOfTagList() != null
                        ? response.getValuesOfTagList().size() : 0)
                + " aid=" + response.getAid()
                + " app=" + response.getEmvAppLabel()
                + " cvm=" + response.getPinEnterMode()
                + " pinBlock=" + EasyLog.has(response.getPinBlock())
                + " emvResult=" + response.getEmvResult()
                + " tvr=" + response.getTvr() + " tsi=" + response.getTsi());
    }

    /** Chip and contactless wait for the host app's bank answer; magstripe and manual don't. */
    static boolean waitsForBank(@Nullable CardType type) {
        return type == CardType.INSERT || type == CardType.CLSS;
    }

    /**
     * The completeTransaction that answered "PIN required", when this is the Single Tap's second
     * send; else null.
     */
    @Nullable
    private CompleteCallbacks askedForPin() {
        Completion previous = last;
        AuthResult answer = previous != null ? previous.answer : null;
        return answer != null && answer.isPinRequired() ? previous.callbacks : null;
    }

    /** Ready for one completeTransaction: a new wait for this card data, no answer yet. */
    private Completion openWait(TransResponse response) {
        Completion completion = new Completion(response);
        last = completion;
        waiting.set(completion);
        return completion;
    }

    /**
     * The acceptance app owns the host conversation: it sends its own confirmation / reversal
     * after {@code startTransaction} / {@code completeTransaction}, so the terminal must neither
     * acknowledge nor reverse — and must not report an acknowledgement that reaches no host.
     */
    @Override
    public boolean closesAtHost() {
        return false;
    }

    public boolean isWaitingForCompletion() {
        return waiting.get() != null;
    }

    /**
     * Supplies the host response to a paused transaction (chip or contactless). Returns
     * {@code false} if this session is not currently waiting for completion.
     */
    public boolean complete(@NonNull CompleteTransRequest request,
            @NonNull CompleteCallbacks completeCb) {
        Completion completion = waiting.getAndSet(null);
        if (completion == null) {
            return false;
        }
        completion.callbacks = completeCb;
        completion.answer = SdkMapper.toAuthResult(request);
        completion.done.countDown();
        return true;
    }

    /** Unblocks any waiting session cleanly on cancellation or client crash. */
    public void cancelPendingCompletion(@NonNull String reason) {
        Completion completion = waiting.getAndSet(null);
        if (completion != null) {
            SdkLog.w("9.0", "completion abandoned: " + reason);
            completion.answer = AuthResult.declined("17", reason);
            completion.done.countDown();
        }
    }

    /** Called for each {@link TransactionStepEvent} emitted by {@code PosTerminal.Transaction}. */
    public void onTransactionStep(@NonNull TransactionStepEvent event) {
        TransactionStep step = event.getStep();
        if (!startDelivered.get()) {
            callbacks.onStep(step.name(), event.getMessage());
        }
        if (step == TransactionStep.APPROVED) {
            approvedByTerminal = true;
            outcomeEvent.compareAndSet(null, event);
        } else if (step == TransactionStep.DECLINED) {
            approvedByTerminal = false;
            outcomeEvent.compareAndSet(null, event);
            declineReason = extractError(event, "Declined");
        } else if (step == TransactionStep.FAILED) {
            declineReason = extractError(event, "Transaction failed");
        } else if (step.isEnd()) {
            onTransactionEnded(event);
        }
    }

    private void onTransactionEnded(TransactionStepEvent endEvent) {
        callbacks.onUiDismiss();
        TransactionStep step = endEvent.getStep();
        SdkLog.i("9.2", "transaction ended: " + step
                + " cardDataDelivered=" + startDelivered.get()
                + " terminalApproved=" + approvedByTerminal
                + (declineReason != null ? " reason=" + declineReason : ""));
        String message = extractError(endEvent, step.getLabel());

        if (!startDelivered.get()) {
            String code = step == TransactionStep.CANCELLED
                    ? ResultCode.CANCELLED : ResultCode.TRANSACTION_FAILED;
            deliverStartFailure(BaseResponse.failure(code,
                    declineReason != null ? declineReason : message));
            return;
        }

        Completion lastWait = last;
        CompleteCallbacks cb = lastWait != null ? lastWait.callbacks : null;
        if (cb == null || !completeDelivered.compareAndSet(false, true)) {
            return;
        }

        if (step == TransactionStep.COMPLETED && approvedByTerminal) {
            TransResponse done = copyForCompletion(ResultCode.SUCCESS, "Success",
                    EmvTransResult.ONLINE_APPROVED);
            cb.onCompleteSuccess(done);
        } else if (step == TransactionStep.COMPLETED) {
            TransResponse declined = copyForCompletion(ResultCode.TRANSACTION_FAILED,
                    declineReason != null ? declineReason : "Declined by card",
                    EmvTransResult.ONLINE_DENIED);
            cb.onCompleteSuccess(declined);
        } else {
            String code = step == TransactionStep.CANCELLED
                    ? ResultCode.CANCELLED : ResultCode.TRANSACTION_FAILED;
            cb.onCompleteFailure(BaseResponse.failure(code,
                    declineReason != null ? declineReason : message));
        }
    }

    /**
     * completeTransaction's answer: the card data handed over at the start, with what changed at
     * the 2nd GENERATE AC taken from the card's APPROVED / DECLINED step (field 55, TVR, TSI, ATC
     * and the TC). A value that step does not carry keeps the start's value; the ARQC stays the
     * start's, it is what the bank saw.
     */
    private TransResponse copyForCompletion(String code, String message, EmvTransResult outcome) {
        TransResponse out = copyStart(code, message, outcome);
        TransactionStepEvent after = outcomeEvent.get();
        if (after == null) {
            SdkLog.w("9.3", "completion: no APPROVED / DECLINED step, card data from the start");
            return out;
        }
        String iccData = valueOf(after, TransactionStepEvent.KEY_ICC_DATA);
        String tvr = valueOf(after, TransactionStepEvent.KEY_TVR);
        String tsi = valueOf(after, TransactionStepEvent.KEY_TSI);
        String atc = valueOf(after, TransactionStepEvent.KEY_ATC);
        String cryptogram = valueOf(after, TransactionStepEvent.KEY_CRYPTOGRAM);
        String cid = valueOf(after, TransactionStepEvent.KEY_CID);
        if (iccData != null) {
            out.setCardData(iccData);
        }
        if (tvr != null) {
            out.setTvr(tvr);
        }
        if (tsi != null) {
            out.setTsi(tsi);
        }
        if (atc != null) {
            out.setAtc(atc);
        }
        boolean tc = isTc(cid);
        if (tc && cryptogram != null) {
            out.setTc(cryptogram);
        }
        SdkLog.i("9.3", "completion card data from the 2nd GENERATE AC: cid=" + cid
                + (tc ? " (TC)" : "") + " tvr=" + out.getTvr() + " tsi=" + out.getTsi()
                + " atc=" + out.getAtc() + " field55=" + EasyLog.len(out.getCardData()));
        return out;
    }

    /** 9F27 bits 8-7: 01 = TC. */
    static boolean isTc(@Nullable String cidHex) {
        if (cidHex == null || cidHex.length() < 2) {
            return false;
        }
        try {
            return (Integer.parseInt(cidHex.substring(0, 2), 16) & 0xC0) == 0x40;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** The step's value, or null when it has none (getString would give "—"). */
    @Nullable
    private static String valueOf(TransactionStepEvent event, String key) {
        Object v = event.get(key);
        String s = v != null ? v.toString() : null;
        return s == null || s.isEmpty() ? null : s;
    }

    private TransResponse copyStart(String code, String message, EmvTransResult outcome) {
        Completion lastWait = last;
        TransResponse base = lastWait != null ? lastWait.response : null;
        TransResponse out = new TransResponse();
        if (base != null) {
            out.setCardData(base.getCardData());
            out.setPan(base.getPan());
            out.setMaskedPan(base.getMaskedPan());
            out.setCardType(base.getCardType());
            out.setAid(base.getAid());
            out.setTvr(base.getTvr());
            out.setTsi(base.getTsi());
            out.setAtc(base.getAtc());
            out.setArqc(base.getArqc());
            out.setTc(base.getTc());
            out.setIssuerName(base.getIssuerName());
            out.setHasPin(base.isHasPin());
            out.setPinEnterMode(base.getPinEnterMode());
        }
        out.setResultCode(code);
        out.setResultMessage(message);
        out.setEmvResult(outcome);
        return out;
    }

    private void deliverStartSuccess(TransResponse response) {
        if (startDelivered.compareAndSet(false, true)) {
            callbacks.onUiDismiss();
            callbacks.onStartSuccess(response);
        }
    }

    private void deliverStartFailure(BaseResponse error) {
        if (startDelivered.compareAndSet(false, true)) {
            SdkLog.w("9.0", "ended before card data reached the host app: "
                    + error.getResultCode() + " " + error.getResultMessage());
            callbacks.onUiDismiss();
            callbacks.onStartFailure(error);
        }
    }

    private static String extractError(TransactionStepEvent event, String fallback) {
        Object err = event.get(TransactionStepEvent.KEY_ERROR);
        if (err != null && !err.toString().isEmpty()) {
            return err.toString();
        }
        return event.getMessage() != null && !event.getMessage().isEmpty()
                ? event.getMessage() : fallback;
    }
}
