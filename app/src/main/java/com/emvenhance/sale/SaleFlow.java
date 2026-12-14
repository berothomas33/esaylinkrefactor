package com.emvenhance.sale;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.host.AuthResult;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.network.SaleCommunicationBehavior;
import com.emvenhance.sdk.EmvTerminalClient;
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
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * One card payment, run the way momkn_card_acceptance runs it against the EMV SDK:
 *
 * <ol>
 *   <li>{@code startTransaction}: the SDK reads the card and hands back its data;</li>
 *   <li>the demo sends the sale / refund to the bank itself (:network);</li>
 *   <li>chip only: {@code completeTransaction} with the bank's answer (2nd GENERATE AC);</li>
 *   <li>the demo closes at the bank: acknowledgement or reversal.</li>
 * </ol>
 *
 * <p>Closing rules are :core's ({@code PosTerminal.closeOnline}): acknowledge an approved sale
 * the card also accepted; reverse when the bank approved but the card did not, or when the
 * bank's answer is unusable; send nothing when the request never left
 * ({@link AuthResult#isNotSent()}), was declined, or asked for the PIN (Single Tap).
 *
 * <p>SDK callbacks arrive on SDK threads; all bank calls run on this flow's own worker thread and
 * the {@link Listener} is called on the main thread.
 */
public final class SaleFlow {

    private static final String TAG = "DemoSale";
    private static final long CLOSE_AT_BANK_TIMEOUT_S = 15;

    public interface Listener {
        void onStatus(@NonNull String message);

        void onResult(@NonNull SaleResult result);
    }

    private final EmvTerminalClientInterface terminal;
    private final SaleCommunicationBehavior bank;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            r -> new Thread(r, "DemoSaleBank"));

    private TransactionType type;
    private long amountMinor;
    @Nullable
    private String referenceNumber;
    private String asyncRequestId;

    public SaleFlow(@NonNull Context context, @NonNull SaleCommunicationBehavior bank,
            @NonNull Listener listener) {
        this.terminal = EmvTerminalClient.getInstance(context);
        this.bank = bank;
        this.listener = listener;
    }

    public void start(TransactionType type, long amountMinor, @Nullable String referenceNumber) {
        this.type = type;
        this.amountMinor = amountMinor;
        this.referenceNumber = referenceNumber;
        this.asyncRequestId = UUID.randomUUID().toString();
        status("Present the card");
        terminal.startTransaction(SaleConfigs.cardRequest(type, amountMinor, referenceNumber),
                cardCallback(card -> worker.execute(() -> goOnline(card)), null));
    }

    /** Stops the worker; call when the screen goes away for good. */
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
     * send the same sale again — same request id; :network marks it "ST".
     */
    private void singleTap(TransResponse card, TransactionConfig firstSent) {
        status("The bank asks for the PIN");
        terminal.startTransaction(SaleConfigs.singleTapPinRequest(amountMinor),
                cardCallback(pinRead -> worker.execute(() -> {
                    status("Sending to the bank with the PIN…");
                    TransactionConfig resent = firstSent.withOnlinePinBlock(pinRead.getPinBlock());
                    AuthResult answer = bank.connectToHost(resent).blockingGet();
                    Log.i(TAG, "bank (Single Tap): " + describe(answer));
                    finish(card, resent, answer);
                }), "PIN entry"));
    }

    private void finish(TransResponse card, TransactionConfig sent, AuthResult answer) {
        if (card.getCardType() == CardType.INSERT) {
            completeChip(card, sent, answer);
        } else {
            deliver(closeAtBank(sent, answer, true), card, answer, null);
        }
    }

    /** Chip: the card makes the final decision on the bank's answer (2nd GENERATE AC). */
    private void completeChip(TransResponse card, TransactionConfig sent, AuthResult answer) {
        status("Finishing with the card…");
        terminal.completeTransaction(toCompleteRequest(answer), new TransactionCallback() {
            @Override
            public void onStep(@NonNull String step, @Nullable String message) {
            }

            @Override
            public void onSuccess(@NonNull TransResponse done) {
                boolean cardAccepted = ResultCode.SUCCESS.equals(done.getResultCode());
                worker.execute(() -> deliver(closeAtBank(sent, answer, cardAccepted), card,
                        answer, cardAccepted ? null : done.getResultMessage()));
            }

            @Override
            public void onFailure(@NonNull BaseResponse error) {
                worker.execute(() -> deliver(closeAtBank(sent, answer, false), card, answer,
                        error.getResultMessage()));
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
        try {
            boolean done = call.run();
            String result = what + (done ? " sent" : " timed out");
            Log.i(TAG, result);
            return result;
        } catch (RuntimeException e) {
            String result = what + " failed: " + e.getMessage();
            Log.w(TAG, result);
            return result;
        }
    }

    private void deliver(@Nullable String closing, TransResponse card, AuthResult answer,
            @Nullable String cardRefusal) {
        SaleResult result;
        if (answer.isApproved() && cardRefusal == null) {
            result = SaleResult.approved(answer.getAuthCode(), card.getMaskedPan(), closing);
        } else if (answer.isApproved()) {
            result = SaleResult.declined("Declined by the card", cardRefusal, null,
                    card.getMaskedPan(), closing);
        } else if (answer.isFailed()) {
            result = SaleResult.failed(answer.getMessage(), closing);
        } else {
            result = SaleResult.declined("Declined by the bank", answer.getMessage(),
                    answer.getResponseCode(), card.getMaskedPan(), closing);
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
        } else if (answer.isFailed() || answer.isPinRequired()) {
            request.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_FAILED);
        } else {
            request.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_DENIED);
            request.setResponseCode(answer.getResponseCode());
        }
        return request;
    }

    private TransactionCallback cardCallback(Consumer<TransResponse> onCard,
            @Nullable String what) {
        return new TransactionCallback() {
            @Override
            public void onStep(@NonNull String step, @Nullable String message) {
                if (message != null && !message.isEmpty()) {
                    status(message);
                }
            }

            @Override
            public void onSuccess(@NonNull TransResponse card) {
                onCard.accept(card);
            }

            @Override
            public void onFailure(@NonNull BaseResponse error) {
                String message = (what != null ? what + ": " : "") + error.getResultMessage()
                        + " (" + error.getResultCode() + ")";
                main.post(() -> listener.onResult(SaleResult.failed(message, null)));
            }
        };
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
