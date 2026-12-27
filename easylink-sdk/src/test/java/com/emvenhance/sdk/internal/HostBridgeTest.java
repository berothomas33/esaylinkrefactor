package com.emvenhance.sdk.internal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.card.EntryMethod;
import com.emvenhance.core.emv.EmvTransResult;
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

            @Override
            public io.reactivex.rxjava3.core.Single<AuthResult> resendWithPin(
                    TransactionConfig config) {
                return io.reactivex.rxjava3.core.Single.never();
            }
        }.closesAtHost());
    }

    /** Mutation check: make magstripe or manual wait for completeTransaction and this fails. */
    @Test
    public void magstripeAndManualCompleteImmediatelyWithoutWaitingForCompleteTransaction() {
        for (EntryMethod method : new EntryMethod[] {EntryMethod.MAGNETIC, EntryMethod.MANUAL}) {
            RecordingCallbacks callbacks = new RecordingCallbacks();
            HostBridge session = new HostBridge(callbacks, 5_000L);

            AuthResult auth = session.connectToHost(configWithEntry(method)).blockingGet();

            // "00" for the kernel only: the bank's answer is the acceptance app's.
            assertTrue(method.name(), auth.isApproved());
            assertTrue(method.name(), auth.isHandedToHost());
            assertEquals("00", auth.getResponseCode());
            assertEquals(null, auth.getArpc());
            assertEquals(null, auth.getIssuerScript());
            assertFalse(method.name(), session.isWaitingForCompletion());
            assertNotNull(callbacks.startSuccess.get());
            assertEquals(method == EntryMethod.MAGNETIC ? CardType.MAG : CardType.KEY_ENTRY,
                    callbacks.startSuccess.get().getCardType());
            assertTrue(callbacks.uiDismissCount.get() >= 1);
        }
    }

    /** Mutation check: let a tap release at once again (wait for INSERT only) and this fails. */
    @Test
    public void contactlessPausesUntilCompleteTransactionLikeChip() throws Exception {
        RecordingCallbacks callbacks = new RecordingCallbacks();
        HostBridge session = new HostBridge(callbacks, 5_000L);
        ExecutorService bg = Executors.newSingleThreadExecutor();
        try {
            Future<AuthResult> online = bg.submit(() -> session.connectToHost(
                    configWithEntry(EntryMethod.CONTACTLESS)).blockingGet());
            assertTrue(callbacks.startLatch.await(2, TimeUnit.SECONDS));
            assertEquals(CardType.CLSS, callbacks.startSuccess.get().getCardType());
            assertTrue(session.isWaitingForCompletion());

            CompleteTransRequest req = new CompleteTransRequest();
            req.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_APPROVED);
            req.setResponseCode("00");
            RecordingComplete done = new RecordingComplete();
            assertTrue(session.complete(req, done));

            AuthResult answer = online.get(2, TimeUnit.SECONDS);
            assertTrue(answer.isApproved());
            assertFalse("a tap's answer is the bank's now", answer.isHandedToHost());

            session.onTransactionStep(TransactionStepEvent.of(TransactionStep.APPROVED));
            session.onTransactionStep(TransactionStepEvent.of(TransactionStep.COMPLETED));
            assertEquals(ResultCode.SUCCESS, done.success.get().getResultCode());
        } finally {
            bg.shutdownNow();
        }
    }

    /**
     * Single Tap in the host app's sale: "PIN required" in completeTransaction, the kernel sends
     * the same sale again with the PIN, and that send is the answer to that completeTransaction;
     * the final answer is a second completeTransaction. Mutation checks: send the PIN round
     * through startTransaction's callback, or don't wait again, or let resendWithPin read
     * {@code last} after openWait (the new wait, no callbacks yet), and this fails.
     */
    @Test
    public void singleTapAnswersThePinRequestWithThePinBlockThenWaitsForTheFinalAnswer()
            throws Exception {
        RecordingCallbacks callbacks = new RecordingCallbacks();
        HostBridge session = new HostBridge(callbacks, 5_000L);
        TransactionConfig tap = configWithEntry(EntryMethod.CONTACTLESS);
        ExecutorService bg = Executors.newSingleThreadExecutor();
        try {
            Future<AuthResult> first = bg.submit(() -> session.connectToHost(tap).blockingGet());
            assertTrue(callbacks.startLatch.await(2, TimeUnit.SECONDS));
            assertTrue(session.isWaitingForCompletion());

            CompleteTransRequest pin = new CompleteTransRequest();
            pin.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_PIN_REQUIRED);
            RecordingComplete askedForPin = new RecordingComplete();
            assertTrue(session.complete(pin, askedForPin));
            assertTrue(first.get(2, TimeUnit.SECONDS).isPinRequired());
            assertEquals(0, askedForPin.calls.get());

            Future<AuthResult> second = bg.submit(() -> session.resendWithPin(
                    tap.withOnlinePinBlock("0123456789ABCDEF")).blockingGet());
            assertTrue(askedForPin.latch.await(2, TimeUnit.SECONDS));
            TransResponse withPin = askedForPin.success.get();
            assertNotNull(withPin);
            assertEquals("0123456789ABCDEF", withPin.getPinBlock());
            assertEquals(EmvTransResult.EMV_ONLINE_REQUEST, withPin.getEmvResult());
            assertEquals("startTransaction is answered once", 1, callbacks.startCount.get());
            assertTrue(session.isWaitingForCompletion());

            CompleteTransRequest approved = new CompleteTransRequest();
            approved.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_APPROVED);
            approved.setResponseCode("00");
            RecordingComplete finalAnswer = new RecordingComplete();
            assertTrue(session.complete(approved, finalAnswer));
            assertTrue(second.get(2, TimeUnit.SECONDS).isApproved());

            session.onTransactionStep(TransactionStepEvent.of(TransactionStep.APPROVED));
            session.onTransactionStep(TransactionStepEvent.of(TransactionStep.COMPLETED));

            assertEquals(ResultCode.SUCCESS, finalAnswer.success.get().getResultCode());
            assertEquals(1, finalAnswer.calls.get());
            assertEquals("one call, one answer", 1, askedForPin.calls.get());
        } finally {
            bg.shutdownNow();
        }
    }

    /**
     * Single Tap's resend waits for the bank's final answer whatever its card type (no EMV result
     * maps to UNKNOWN, which alone would not wait), and its wait is open before the card data
     * goes out: the host app answers inside the callback, on the same thread. Mutations: the
     * resend waits only for chip and tap → the answer is refused and the card gets "handed to
     * the host app" → fails; the wait opened after the hand-over → the answer is refused → fails.
     */
    @Test
    public void singleTapResendWaitsForTheFinalAnswerWhateverTheCardType() throws Exception {
        RecordingCallbacks callbacks = new RecordingCallbacks();
        HostBridge session = new HostBridge(callbacks, 5_000L);
        ExecutorService bg = Executors.newSingleThreadExecutor();
        try {
            Future<AuthResult> first = bg.submit(() -> session.connectToHost(
                    configWithEntry(EntryMethod.CONTACTLESS)).blockingGet());
            assertTrue(callbacks.startLatch.await(2, TimeUnit.SECONDS));
            CompleteTransRequest pin = new CompleteTransRequest();
            pin.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_PIN_REQUIRED);
            CompleteTransRequest approved = new CompleteTransRequest();
            approved.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_APPROVED);
            approved.setResponseCode("00");
            AtomicReference<TransResponse> withPin = new AtomicReference<>();
            boolean[] finalTaken = new boolean[1];
            assertTrue(session.complete(pin, new HostBridge.CompleteCallbacks() {
                @Override
                public void onCompleteSuccess(@NonNull TransResponse response) {
                    withPin.set(response);
                    finalTaken[0] = session.complete(approved, new RecordingComplete());
                }

                @Override
                public void onCompleteFailure(@NonNull BaseResponse error) {
                }
            }));
            assertTrue(first.get(2, TimeUnit.SECONDS).isPinRequired());

            TransactionConfig noEmvResult = new TransactionConfig(TransactionType.SALE, 5000L,
                    EntryMethod.CONTACTLESS).withOnlinePinBlock("0123456789ABCDEF");
            AuthResult answer = bg.submit(() -> session.resendWithPin(noEmvResult).blockingGet())
                    .get(2, TimeUnit.SECONDS);

            assertEquals(CardType.UNKNOWN, withPin.get().getCardType());
            assertTrue("the final answer is taken", finalTaken[0]);
            assertFalse(answer.isHandedToHost());
            assertTrue(answer.isApproved());
        } finally {
            bg.shutdownNow();
        }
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

    /**
     * HostBridge.complete is the only gate for completeTransaction: a request that comes when
     * nothing waits (before the hand-over, or after the wait timed out) is refused and never
     * read. Mutation: complete without its compareAndSet → accepted → fails.
     */
    @Test
    public void aCompleteWithNothingWaitingIsRefusedAndNeverRead() {
        HostBridge session = new HostBridge(new RecordingCallbacks(), 60L);
        HostBridge.CompleteCallbacks never = new HostBridge.CompleteCallbacks() {
            @Override
            public void onCompleteSuccess(@NonNull TransResponse response) {
                throw new AssertionError("a refused completeTransaction was answered");
            }

            @Override
            public void onCompleteFailure(@NonNull BaseResponse error) {
                throw new AssertionError("a refused completeTransaction was answered");
            }
        };
        CompleteTransRequest approved = new CompleteTransRequest();
        approved.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_APPROVED);
        approved.setResponseCode("00");

        assertFalse("before the hand-over", session.complete(approved, never));
        AuthResult timedOut = session.connectToHost(configWithEntry(EntryMethod.CHIP)).blockingGet();
        assertTrue(timedOut.isFailed());
        assertFalse("after the wait timed out", session.complete(approved, never));
    }

    /**
     * One answer per wait: a second completeTransaction for the same wait is refused, even when
     * it comes before the sale has read the first (here both come inside onStartSuccess).
     * Mutation: complete() reads the wait without taking it (get, not getAndSet) → the second is
     * accepted and replaces the first → fails.
     */
    @Test
    public void aSecondCompleteForTheSameWaitIsRefused() {
        CompleteTransRequest approved = new CompleteTransRequest();
        approved.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_APPROVED);
        approved.setResponseCode("00");
        CompleteTransRequest declined = new CompleteTransRequest();
        declined.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_DENIED);
        declined.setResponseCode("05");
        AtomicReference<HostBridge> session = new AtomicReference<>();
        boolean[] accepted = new boolean[2];
        session.set(new HostBridge(new HostBridge.Callbacks() {
            @Override
            public void onStep(@NonNull String step, @Nullable String message) {
            }

            @Override
            public void onStartSuccess(@NonNull TransResponse response) {
                accepted[0] = session.get().complete(approved, new RecordingComplete());
                accepted[1] = session.get().complete(declined, new RecordingComplete());
            }

            @Override
            public void onStartFailure(@NonNull BaseResponse error) {
            }

            @Override
            public void onUiDismiss() {
            }
        }, 5_000L));

        AuthResult answer = session.get().connectToHost(configWithEntry(EntryMethod.CHIP))
                .blockingGet();

        assertTrue("the first is accepted", accepted[0]);
        assertFalse("the second is refused", accepted[1]);
        assertTrue("the first answer stays", answer.isApproved());
    }

    /**
     * A cancel while the sale waits for completeTransaction releases the wait at once: the card
     * gets the cancel as a decline ("17"), nothing stays waiting, and a completeTransaction after
     * it is refused. Mutation: no countDown in cancelPendingCompletion → the sale waits out its
     * 5 s → fails.
     */
    @Test
    public void aCancelWhileWaitingReleasesTheWaitAtOnce() throws Exception {
        RecordingCallbacks callbacks = new RecordingCallbacks();
        HostBridge session = new HostBridge(callbacks, 5_000L);
        ExecutorService bg = Executors.newSingleThreadExecutor();
        try {
            Future<AuthResult> online = bg.submit(() -> session.connectToHost(
                    configWithEntry(EntryMethod.CHIP)).blockingGet());
            assertTrue(callbacks.startLatch.await(2, TimeUnit.SECONDS));
            assertTrue(session.isWaitingForCompletion());

            session.cancelPendingCompletion("Cancelled by caller");

            AuthResult answer = online.get(2, TimeUnit.SECONDS);
            assertFalse(answer.isApproved());
            assertFalse(answer.isFailed());
            assertEquals("17", answer.getResponseCode());
            assertEquals("Cancelled by caller", answer.getMessage());
            assertFalse(session.isWaitingForCompletion());
            CompleteTransRequest late = new CompleteTransRequest();
            late.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_APPROVED);
            assertFalse("after the cancel", session.complete(late, new RecordingComplete()));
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

    @Test
    public void completionCarriesTheSecondGenerateAcDataFromTheOutcomeStep() throws Exception {
        TransactionConfig chip = configWithEntry(EntryMethod.CHIP);
        chip = chip.withEmvResult(new EmvTransactionResult.Builder()
                .pan("4111111111111111")
                .entryMethod(EntryMethod.CHIP)
                .tvr("0000008000").tsi("6800").atc("0011").arqc("AA11BB22CC33DD44")
                .build());
        TransResponse done = completeChip(chip, TransactionStepEvent.builder(TransactionStep.APPROVED)
                .put(TransactionStepEvent.KEY_ICC_DATA, "9F2608112233445566778899F2701409F36020012")
                .put(TransactionStepEvent.KEY_TVR, "0000000000")
                .put(TransactionStepEvent.KEY_TSI, "E800")
                .put(TransactionStepEvent.KEY_ATC, "0012")
                .put(TransactionStepEvent.KEY_CRYPTOGRAM, "1122334455667788")
                .put(TransactionStepEvent.KEY_CID, "40")
                .build());

        assertEquals(ResultCode.SUCCESS, done.getResultCode());
        assertEquals("9F2608112233445566778899F2701409F36020012", done.getCardData());
        assertEquals("0000000000", done.getTvr());
        assertEquals("E800", done.getTsi());
        assertEquals("0012", done.getAtc());
        assertEquals("1122334455667788", done.getTc());
        assertEquals("the ARQC stays the one the bank saw", "AA11BB22CC33DD44", done.getArqc());
    }

    @Test
    public void completionKeepsTheStartValuesTheOutcomeStepDoesNotCarry() throws Exception {
        TransactionConfig chip = configWithEntry(EntryMethod.CHIP);
        chip = chip.withEmvResult(new EmvTransactionResult.Builder()
                .pan("4111111111111111")
                .entryMethod(EntryMethod.CHIP)
                .tvr("0000008000").tsi("6800").atc("0011")
                .build());
        TransResponse done = completeChip(chip, TransactionStepEvent.builder(TransactionStep.APPROVED)
                .put(TransactionStepEvent.KEY_TVR, "")
                .put(TransactionStepEvent.KEY_CID, "00")
                .put(TransactionStepEvent.KEY_CRYPTOGRAM, "1122334455667788")
                .build());

        assertEquals("9F26020102", done.getCardData());
        assertEquals("0000008000", done.getTvr());
        assertEquals("6800", done.getTsi());
        assertEquals("0011", done.getAtc());
        assertEquals("an AAC is not a TC", null, done.getTc());
    }

    @Test
    public void cidTcIsBits87Equal01() {
        assertTrue(HostBridge.isTc("40"));
        assertTrue(HostBridge.isTc("41"));
        assertFalse(HostBridge.isTc("00"));
        assertFalse(HostBridge.isTc("80"));
        assertFalse(HostBridge.isTc(null));
        assertFalse(HostBridge.isTc("zz"));
    }

    /** Runs a chip transaction to its end with {@code outcome} as the card's decision step. */
    private static TransResponse completeChip(TransactionConfig chip, TransactionStepEvent outcome)
            throws Exception {
        RecordingCallbacks callbacks = new RecordingCallbacks();
        HostBridge session = new HostBridge(callbacks, 5_000L);
        ExecutorService bg = Executors.newSingleThreadExecutor();
        try {
            Future<AuthResult> online = bg.submit(() -> session.connectToHost(chip).blockingGet());
            assertTrue(callbacks.startLatch.await(2, TimeUnit.SECONDS));
            CompleteTransRequest req = new CompleteTransRequest();
            req.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_APPROVED);
            req.setResponseCode("00");
            AtomicReference<TransResponse> done = new AtomicReference<>();
            assertTrue(session.complete(req, new HostBridge.CompleteCallbacks() {
                @Override
                public void onCompleteSuccess(@NonNull TransResponse response) {
                    done.set(response);
                }

                @Override
                public void onCompleteFailure(@NonNull BaseResponse error) {
                    throw new AssertionError(error.getResultMessage());
                }
            }));
            online.get(2, TimeUnit.SECONDS);
            session.onTransactionStep(outcome);
            session.onTransactionStep(TransactionStepEvent.of(TransactionStep.COMPLETED));
            assertNotNull(done.get());
            return done.get();
        } finally {
            bg.shutdownNow();
        }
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
        final AtomicInteger startCount = new AtomicInteger();
        final AtomicReference<BaseResponse> startFailure = new AtomicReference<>();
        final AtomicInteger uiDismissCount = new AtomicInteger();

        @Override
        public void onStep(@NonNull String step, @Nullable String message) {
        }

        @Override
        public void onStartSuccess(@NonNull TransResponse response) {
            startCount.incrementAndGet();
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

    private static final class RecordingComplete implements HostBridge.CompleteCallbacks {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();
        final AtomicReference<TransResponse> success = new AtomicReference<>();

        @Override
        public void onCompleteSuccess(@NonNull TransResponse response) {
            calls.incrementAndGet();
            success.set(response);
            latch.countDown();
        }

        @Override
        public void onCompleteFailure(@NonNull BaseResponse error) {
            calls.incrementAndGet();
            latch.countDown();
        }
    }
}
