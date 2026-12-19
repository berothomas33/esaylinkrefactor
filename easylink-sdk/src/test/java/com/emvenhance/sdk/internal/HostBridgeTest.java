package com.emvenhance.sdk.internal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.card.EntryMethod;
import com.emvenhance.core.emv.EmvTransactionResult;
import com.emvenhance.core.host.AuthResult;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionStep;
import com.emvenhance.core.transaction.TransactionStepEvent;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.sdk.dto.BaseResponse;
import com.emvenhance.sdk.dto.CompleteTransRequest;
import com.emvenhance.sdk.dto.TransResponse;
import com.emvenhance.sdk.model.CardType;
import com.emvenhance.sdk.model.ResultCode;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public class HostBridgeTest {

    @Test
    public void terminalLeavesAcknowledgementAndReversalToTheAcceptanceApp() {
        HostBridge session = new HostBridge(new RecordingCallbacks(), 5_000L);

        assertFalse(session.closesAtHost());
        assertTrue(new com.emvenhance.core.host.CommunicationBehavior() {
            @Override
            public io.reactivex.rxjava3.core.Single<AuthResult> connectToHost(
                    TransactionConfig config) {
                return io.reactivex.rxjava3.core.Single.never();
            }
        }.closesAtHost());
    }

    @Test
    public void contactlessCompletesImmediatelyWithoutWaitingForCompleteTransaction() {
        RecordingCallbacks callbacks = new RecordingCallbacks();
        HostBridge session = new HostBridge(callbacks, 5_000L);

        TransactionConfig clssConfig = configWithEntry(EntryMethod.CONTACTLESS);
        AuthResult auth = session.connectToHost(clssConfig).blockingGet();

        // "00" for the kernel only: the bank's answer is the acceptance app's.
        assertTrue(auth.isApproved());
        assertTrue(auth.isHandedToHost());
        assertEquals("00", auth.getResponseCode());
        assertEquals(null, auth.getArpc());
        assertEquals(null, auth.getIssuerScript());
        assertFalse(session.isWaitingForCompletion());
        assertNotNull(callbacks.startSuccess.get());
        assertEquals(CardType.CLSS, callbacks.startSuccess.get().getCardType());
        assertTrue(callbacks.uiDismissCount.get() >= 1);
    }

    @Test
    public void chipPausesUntilCompleteTransactionThenReportsZeroOnApproval() throws Exception {
        RecordingCallbacks callbacks = new RecordingCallbacks();
        HostBridge session = new HostBridge(callbacks, 5_000L);
        TransactionConfig chipConfig = configWithEntry(EntryMethod.CHIP);

        ExecutorService bg = Executors.newSingleThreadExecutor();
        try {
            Future<AuthResult> onlineFuture = bg.submit(
                    () -> session.connectToHost(chipConfig).blockingGet());

            assertTrue("Expected startSuccess callback",
                    callbacks.startLatch.await(2, TimeUnit.SECONDS));
            assertEquals(CardType.INSERT, callbacks.startSuccess.get().getCardType());
            assertTrue(session.isWaitingForCompletion());

            CompleteTransRequest completeReq = new CompleteTransRequest();
            completeReq.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_APPROVED);
            completeReq.setResponseCode("00");
            completeReq.setAuthCode("AUTH01");

            AtomicReference<TransResponse> completeOk = new AtomicReference<>();
            boolean accepted = session.complete(completeReq,
                    new HostBridge.CompleteCallbacks() {
                        @Override
                        public void onCompleteSuccess(@NonNull TransResponse response) {
                            completeOk.set(response);
                        }

                        @Override
                        public void onCompleteFailure(@NonNull BaseResponse error) {
                            throw new AssertionError("Unexpected complete failure: " + error.getResultMessage());
                        }
                    });
            assertTrue(accepted);

            AuthResult answer = onlineFuture.get(2, TimeUnit.SECONDS);
            assertTrue(answer.isApproved());
            assertFalse("a chip answer is the bank's", answer.isHandedToHost());
            assertEquals("AUTH01", answer.getAuthCode());

            session.onTransactionStep(TransactionStepEvent.of(TransactionStep.APPROVED));
            session.onTransactionStep(TransactionStepEvent.of(TransactionStep.COMPLETED));

            assertNotNull(completeOk.get());
            assertEquals(ResultCode.SUCCESS, completeOk.get().getResultCode());
        } finally {
            bg.shutdownNow();
        }
    }

    @Test
    public void chipDeclineAfterCompleteReturnsNonZeroResultCodeForReversal() throws Exception {
        RecordingCallbacks callbacks = new RecordingCallbacks();
        HostBridge session = new HostBridge(callbacks, 5_000L);
        TransactionConfig chipConfig = configWithEntry(EntryMethod.CHIP);

        ExecutorService bg = Executors.newSingleThreadExecutor();
        try {
            Future<AuthResult> onlineFuture = bg.submit(
                    () -> session.connectToHost(chipConfig).blockingGet());
            assertTrue(callbacks.startLatch.await(2, TimeUnit.SECONDS));

            CompleteTransRequest req = new CompleteTransRequest();
            req.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_APPROVED);
            req.setResponseCode("00");

            AtomicReference<TransResponse> completeResp = new AtomicReference<>();
            session.complete(req, new HostBridge.CompleteCallbacks() {
                @Override
                public void onCompleteSuccess(@NonNull TransResponse response) {
                    completeResp.set(response);
                }

                @Override
                public void onCompleteFailure(@NonNull BaseResponse error) {
                }
            });
            onlineFuture.get(2, TimeUnit.SECONDS);

            session.onTransactionStep(TransactionStepEvent.builder(TransactionStep.DECLINED)
                    .put(TransactionStepEvent.KEY_ERROR, "2nd GAC AAC")
                    .build());
            session.onTransactionStep(TransactionStepEvent.of(TransactionStep.COMPLETED));

            assertNotNull(completeResp.get());
            assertFalse(completeResp.get().isSuccess());
            assertEquals("2nd GAC AAC", completeResp.get().getResultMessage());
        } finally {
            bg.shutdownNow();
        }
    }

    @Test
    public void chipTimesOutFailClosedWhenCompleteNeverArrives() {
        RecordingCallbacks callbacks = new RecordingCallbacks();
        HostBridge session = new HostBridge(callbacks, 60L);
        AuthResult result = session.connectToHost(configWithEntry(EntryMethod.CHIP)).blockingGet();

        assertTrue(result.isFailed());
        assertFalse(session.isWaitingForCompletion());
    }

    @Test
    public void preOnlineCancelDeliversCancelledStartFailure() {
        RecordingCallbacks callbacks = new RecordingCallbacks();
        HostBridge session = new HostBridge(callbacks, 5_000L);

        session.onTransactionStep(TransactionStepEvent.of(TransactionStep.WAITING_FOR_CARD));
        session.onTransactionStep(TransactionStepEvent.of(TransactionStep.CANCELLED));

        assertNotNull(callbacks.startFailure.get());
        assertEquals(ResultCode.CANCELLED, callbacks.startFailure.get().getResultCode());
        assertTrue(callbacks.uiDismissCount.get() >= 1);
    }

    private static TransactionConfig configWithEntry(EntryMethod method) {
        EmvTransactionResult emv = new EmvTransactionResult.Builder()
                .pan("4111111111111111")
                .entryMethod(method)
                .build();
        return new TransactionConfig(TransactionType.SALE, 5000L, method)
                .withIccData("9F26020102")
                .withEmvResult(emv);
    }

    private static final class RecordingCallbacks implements HostBridge.Callbacks {
        final CountDownLatch startLatch = new CountDownLatch(1);
        final AtomicReference<TransResponse> startSuccess = new AtomicReference<>();
        final AtomicReference<BaseResponse> startFailure = new AtomicReference<>();
        final AtomicInteger uiDismissCount = new AtomicInteger();

        @Override
        public void onStep(@NonNull String step, @Nullable String message) {
        }

        @Override
        public void onStartSuccess(@NonNull TransResponse response) {
            startSuccess.set(response);
            startLatch.countDown();
        }

        @Override
        public void onStartFailure(@NonNull BaseResponse error) {
            startFailure.set(error);
            startLatch.countDown();
        }

        @Override
        public void onUiDismiss() {
            uiDismissCount.incrementAndGet();
        }
    }
}
