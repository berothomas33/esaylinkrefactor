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
 *   <li><b>Chip ({@code INSERT}):</b> delivers {@code startTransaction}'s {@link TransResponse}
 *       at {@code ONLINE_AUTHORIZATION} and pauses until {@link #complete} provides the host's
 *       {@link CompleteTransRequest} (2nd GAC + issuer scripts), or until timeout / cancel.</li>
 *   <li><b>Contactless ({@code CLSS}) / Magstripe ({@code MAG}) / Single Tap PIN:</b> delivers
 *       {@code startTransaction}'s {@link TransResponse} and returns an immediate no-2nd-tap
 *       completion ({@link AuthResult#handedToHost}: "00" for the kernel, not a bank approval) so
 *       the terminal releases right away without waiting for {@code completeTransaction}.</li>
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
    private final AtomicBoolean waitingForCompletion = new AtomicBoolean(false);
    private final CountDownLatch completionLatch = new CountDownLatch(1);
    private final AtomicReference<AuthResult> completionAnswer = new AtomicReference<>();
    private final AtomicReference<CompleteCallbacks> completeCallbacks = new AtomicReference<>();
    private final AtomicReference<TransResponse> lastStartResponse = new AtomicReference<>();
    /** The card's APPROVED / DECLINED step: what the kernel holds after the 2nd GENERATE AC. */
    private final AtomicReference<TransactionStepEvent> outcomeEvent = new AtomicReference<>();

    private volatile boolean approvedByTerminal;
    @Nullable
    private volatile String declineReason;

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
            lastStartResponse.set(response);
            boolean chipNeedsSecondGac = response.getCardType() == CardType.INSERT;

            if (chipNeedsSecondGac) {
                waitingForCompletion.set(true);
            }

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
            deliverStartSuccess(response);

            if (!chipNeedsSecondGac) {
                SdkLog.i("7.4", "not chip (" + response.getCardType()
                        + "): no completeTransaction expected, the terminal is released now;"
                        + " the card's APPROVED is the terminal's, the bank's answer is the host app's");
                // Contactless / magstripe / Single Tap PIN: acceptance app never calls
                // completeTransaction(), so release the terminal immediately with no 2nd tap.
                // Not a bank approval: the kernel needs an online result to finish with the card.
                return AuthResult.handedToHost(
                        "Card data handed to the host app; the bank's answer is the host app's");
            }

            SdkLog.i("6.0", "chip: waiting up to " + completeTimeoutMs
                    + " ms for the host app's bank answer (completeTransaction)");
            long waitStart = System.currentTimeMillis();
            try {
                boolean answered = completionLatch.await(completeTimeoutMs, TimeUnit.MILLISECONDS);
                waitingForCompletion.set(false);
                if (!answered) {
                    SdkLog.w("7.2", "no completeTransaction after " + completeTimeoutMs
                            + " ms: the card gets 'online failed'");
                    return AuthResult.failed("Timed out waiting for completeTransaction");
                }
                AuthResult answer = completionAnswer.get();
                SdkLog.i("7.2", "bank answer reached the card after "
                        + (System.currentTimeMillis() - waitStart) + " ms: approved="
                        + (answer != null && answer.isApproved())
                        + " rc=" + (answer != null ? answer.getResponseCode() : null));
                return answer != null ? answer
                        : AuthResult.failed("No completion response provided");
            } catch (InterruptedException e) {
                waitingForCompletion.set(false);
                Thread.currentThread().interrupt();
                SdkLog.w("7.2", "interrupted while waiting for completeTransaction");
                return AuthResult.failed("Interrupted while waiting for completeTransaction");
            }
        });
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
        return waitingForCompletion.get();
    }

    /**
     * Supplies the host response to a paused chip transaction. Returns {@code false} if this
     * session is not currently waiting for completion.
     */
    public boolean complete(@NonNull CompleteTransRequest request,
            @NonNull CompleteCallbacks completeCb) {
        if (!waitingForCompletion.compareAndSet(true, false)) {
            return false;
        }
        completeCallbacks.set(completeCb);
        completionAnswer.set(SdkMapper.toAuthResult(request));
        completionLatch.countDown();
        return true;
    }

    /** Unblocks any waiting chip session cleanly on cancellation or client crash. */
    public void cancelPendingCompletion(@NonNull String reason) {
        if (waitingForCompletion.compareAndSet(true, false)) {
            SdkLog.w("9.0", "chip completion abandoned: " + reason);
            completionAnswer.compareAndSet(null, AuthResult.declined("17", reason));
            completionLatch.countDown();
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

        CompleteCallbacks cb = completeCallbacks.get();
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
        TransResponse base = lastStartResponse.get();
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
