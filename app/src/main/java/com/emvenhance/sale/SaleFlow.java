package com.emvenhance.sale;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.host.AuthResult;
import com.emvenhance.core.host.CommunicationBehavior;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.sdk.EmvTerminalClientInterface;
import com.emvenhance.sdk.callback.TransactionCallback;
import com.emvenhance.sdk.dto.BaseResponse;
import com.emvenhance.sdk.dto.CompleteTransRequest;
import com.emvenhance.sdk.dto.TransResponse;
import com.emvenhance.sdk.model.CardType;
import com.emvenhance.sdk.model.ResultCode;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * One card payment, run the way momkn_card_acceptance runs it against the EMV SDK:
 *
 * <ol>
 *   <li>{@code startTransaction}: the SDK shows its card search screen, reads the card and hands
 *       back its data;</li>
 *   <li>the demo sends the sale / refund to the bank itself (:network);</li>
 *   <li>chip only: {@code completeTransaction} with the bank's answer (2nd GENERATE AC);</li>
 *   <li>the demo closes at the bank: acknowledgement or reversal.</li>
 * </ol>
 *
 * <p>The closing follows :core's rules ({@code PosTerminal.Transaction.closeLast / onEnding}):
 * acknowledge a sale the bank approved and the card accepted; reverse one the bank approved but
 * the card refused, or whose answer is unusable; send nothing when the request never left
 * ({@link AuthResult#isNotSent()}) or the bank declined it.
 *
 * <p>SDK callbacks arrive on SDK threads; the bank calls run on this flow's own worker thread and
 * the {@link Listener} is called on the main thread.
 */
public final class SaleFlow {

    private static final String TAG = "DemoSale";
    private static final long CLOSE_AT_BANK_TIMEOUT_S = 60;

    public interface Listener {
        void onStatus(@NonNull String message);

        void onResult(@NonNull SaleResult result);
    }

    private final EmvTerminalClientInterface terminal;
    private final CommunicationBehavior bank;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            r -> new Thread(r, "DemoSaleBank"));

    private TransactionType type;
    private long amountMinor;
    @Nullable
    private String referenceNumber;
    private String asyncRequestId;

    public SaleFlow(@NonNull EmvTerminalClientInterface terminal,
            @NonNull CommunicationBehavior bank, @NonNull Listener listener) {
        this.terminal = terminal;
        this.bank = bank;
        this.listener = listener;
    }

    public void start(TransactionType type, long amountMinor, @Nullable String referenceNumber) {
        this.type = type;
        this.amountMinor = amountMinor;
        this.referenceNumber = referenceNumber;
        this.asyncRequestId = UUID.randomUUID().toString();
        status("Reading the card…");
        terminal.startTransaction(SaleConfigs.cardRequest(type, amountMinor, referenceNumber),
                cardCallback(card -> onWorker(() -> goOnline(card)), null));
    }

    /** Cancels the card part; once the card is read, the sale runs to its end. */
    public void cancel() {
        terminal.cancelTransaction();
    }

    /** Stops the worker once the running step is done; call when the screen goes away for good. */
    public void dispose() {
        worker.shutdown();
    }

    private void goOnline(TransResponse card) {
        status("Sending to the bank…");
        TransactionConfig sent = SaleConfigs.toSaleConfig(type, amountMinor, referenceNumber,
                asyncRequestId, card);
        AuthResult answer = bank.connectToHost(sent).blockingGet();
        Log.i(TAG, "bank: " + describe(answer));
        if (answer.isPinRequired()) {
            singleTap(card, sent);
            return;
        }
        finish(card, sent, answer);
    }

    /**
     * Mastercard Single Tap (RC 90): read the PIN with a second, PIN-only contactless request and
     * send the same sale again, same request id (:network marks it "ST").
     */
    private void singleTap(TransResponse card, TransactionConfig firstSent) {
        status("The bank asks for the PIN");
        terminal.startTransaction(SaleConfigs.singleTapPinRequest(amountMinor),
                cardCallback(pinRead -> onWorker(() -> {
                    status("Sending to the bank with the PIN…");
                    TransactionConfig resent = firstSent.withOnlinePinBlock(pinRead.getPinBlock());
                    AuthResult answer = bank.connectToHost(resent).blockingGet();
                    Log.i(TAG, "bank (Single Tap): " + describe(answer));
                    finish(card, resent, answer);
                }), "PIN entry"));
    }

    private void finish(TransResponse card, TransactionConfig sent, AuthResult answer) {
        if (card.getCardType() == CardType.INSERT) {
            completeChip(sent, answer);
        } else {
            deliver(answer, null, closeAtBank(sent, answer, true));
        }
    }

    /** Chip: the card makes the final decision on the bank's answer (2nd GENERATE AC). */
    private void completeChip(TransactionConfig sent, AuthResult answer) {
        status("Finishing with the card…");
        terminal.completeTransaction(toCompleteRequest(answer), new TransactionCallback() {
            @Override
            public void onStep(@NonNull String step, @Nullable String message) {
            }

            @Override
            public void onSuccess(@NonNull TransResponse done) {
                boolean cardAccepted = ResultCode.SUCCESS.equals(done.getResultCode());
                onWorker(() -> deliver(answer, cardAccepted ? null : done.getResultMessage(),
                        closeAtBank(sent, answer, cardAccepted)));
            }

            @Override
            public void onFailure(@NonNull BaseResponse error) {
                onWorker(() -> deliver(answer, error.getResultMessage(),
                        closeAtBank(sent, answer, false)));
            }
        });
    }

    /** Acknowledges or reverses as the closing rules say; returns what was done, for the screen. */
    @Nullable
    private String closeAtBank(TransactionConfig sent, AuthResult answer, boolean cardAccepted) {
        if (answer.isNotSent()) {
            return null;
        }
        if (answer.isApproved() && cardAccepted) {
            return close("Acknowledgement", () -> bank.acknowledge(sent)
                    .blockingAwait(CLOSE_AT_BANK_TIMEOUT_S, TimeUnit.SECONDS));
        }
        if (answer.isApproved() || answer.isFailed()) {
            return close("Reversal", () -> bank.reverse(sent)
                    .blockingAwait(CLOSE_AT_BANK_TIMEOUT_S, TimeUnit.SECONDS));
        }
        return null;
    }

    private String close(String what, BooleanCall call) {
        status(what + "…");
        String result;
        try {
            result = what + (call.run() ? " sent" : " timed out");
        } catch (RuntimeException e) {
            result = what + " failed: " + e.getMessage();
        }
        Log.i(TAG, result);
        return result;
    }

    /** The bank's answer and, for chip, the card's refusal (null when it accepted). */
    private void deliver(AuthResult answer, @Nullable String cardRefusal, @Nullable String closing) {
        SaleResult result;
        if (answer.isApproved() && cardRefusal == null) {
            result = new SaleResult(SaleResult.Outcome.APPROVED, null, closing);
        } else if (answer.isApproved()) {
            result = new SaleResult(SaleResult.Outcome.CARD_DECLINED, cardRefusal, closing);
        } else if (answer.isFailed() || answer.isNotSent()) {
            result = new SaleResult(SaleResult.Outcome.FAILED, answer.getMessage(), closing);
        } else {
            String rc = answer.getResponseCode();
            result = new SaleResult(SaleResult.Outcome.BANK_DECLINED,
                    answer.getMessage() + (rc != null ? " (RC " + rc + ")" : ""), closing);
        }
        main.post(() -> listener.onResult(result));
    }

    /** The bank's answer in the SDK's terms (the acceptance app's completeAndPrint). */
    static CompleteTransRequest toCompleteRequest(AuthResult answer) {
        CompleteTransRequest request = new CompleteTransRequest();
        if (answer.isApproved()) {
            String rc = answer.getResponseCode();
            request.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_APPROVED);
            request.setResponseCode(rc != null && !rc.isEmpty() ? rc : "00");
            request.setAuthCode(answer.getAuthCode());
            request.setIssuerAuthData(hex(answer.getArpc()));
            // :network hands back tags 71 and 72 together; the SDK joins 71 + 72 the same way.
            request.setIssuerScript71(hex(answer.getIssuerScript()));
            request.setIssuerScript72("");
        } else if (answer.isFailed() || answer.isNotSent() || answer.isPinRequired()) {
            request.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_FAILED);
        } else {
            request.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_DENIED);
            request.setResponseCode(answer.getResponseCode());
        }
        return request;
    }

    /** The card part of a request: the card data goes on, a failure ends the sale. */
    private TransactionCallback cardCallback(Consumer<TransResponse> onCard,
            @Nullable String what) {
        return new TransactionCallback() {
            @Override
            public void onStep(@NonNull String step, @Nullable String message) {
            }

            @Override
            public void onSuccess(@NonNull TransResponse card) {
                onCard.accept(card);
            }

            @Override
            public void onFailure(@NonNull BaseResponse error) {
                String code = error.getResultCode();
                String message = (what != null ? what + ": " : "") + error.getResultMessage();
                SaleResult.Outcome outcome = ResultCode.TERMINAL_BUSY.equals(code)
                        ? SaleResult.Outcome.TERMINAL_BUSY
                        : ResultCode.CANCELLED.equals(code)
                                ? SaleResult.Outcome.CANCELLED : SaleResult.Outcome.FAILED;
                SaleResult result = new SaleResult(outcome, message, null);
                main.post(() -> listener.onResult(result));
            }
        };
    }

    /** Runs on the worker; once disposed (the screen is gone) there is no one to tell, so it is dropped. */
    private void onWorker(Runnable step) {
        try {
            worker.execute(step);
        } catch (RejectedExecutionException gone) {
            Log.w(TAG, "sale step dropped: the sale screen is gone");
        }
    }

    private void status(String message) {
        main.post(() -> listener.onStatus(message));
    }

    private static String describe(AuthResult answer) {
        String state = answer.isApproved() ? "approved" : answer.isNotSent() ? "not sent"
                : answer.isFailed() ? "failed" : answer.isPinRequired() ? "PIN required"
                : "declined";
        return state + " rc=" + answer.getResponseCode() + " " + answer.getMessage();
    }

    static String hex(@Nullable byte[] bytes) {
        if (bytes == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.US, "%02X", b));
        }
        return sb.toString();
    }

    private interface BooleanCall {
        boolean run();
    }
}
