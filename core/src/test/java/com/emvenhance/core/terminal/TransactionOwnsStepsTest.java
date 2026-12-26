package com.emvenhance.core.terminal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.emvenhance.core.card.CardPresence;
import com.emvenhance.core.card.EntryMethod;
import com.emvenhance.core.emv.Field55;
import com.emvenhance.core.host.AuthResult;
import com.emvenhance.core.host.CommunicationBehavior;
import com.emvenhance.core.host.HostDefaults;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionStep;
import com.emvenhance.core.transaction.TransactionType;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Single;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Test;

/**
 * The transaction owns its own step observer: subscribed when it begins, disposed when it ends.
 * The EMV here does nothing: {@code run} waits until the test lets it go and returns with no
 * outcome, so the transaction ends FAILED → ENDING → ERROR, the shortest full life it has.
 */
public class TransactionOwnsStepsTest {

    private final TestBehavior behavior = new TestBehavior();
    private final TestTerminal terminal = new TestTerminal(behavior);

    @After
    public void letTheEmvGo() {
        behavior.release.countDown();
    }

    /** Mutation check: subscribe in the constructor again and this fails. */
    @Test
    public void aTransactionThatNeverBeganHasNoObserver() {
        PosTerminal.Transaction tx = terminal.new Transaction(sale(), HostDefaults.approveAlways());

        assertFalse("nothing may listen before begin()", tx.stepsObserved());
        assertFalse(tx.stepObserverDisposed());
    }

    /** Mutation check: remove stepObserver.dispose() from onEnding and this fails. */
    @Test(timeout = 10_000)
    public void theTransactionsObserverListensFromBeginUntilItsEnd() throws InterruptedException {
        PosTerminal.Transaction tx = terminal.startTransaction(sale());
        awaitOrFail(behavior.running, "the EMV never ran");

        assertTrue("its own observer listens while it runs", tx.stepsObserved());
        assertFalse(tx.stepObserverDisposed());

        Recorder outside = Recorder.of(tx);
        behavior.release.countDown();
        awaitOrFail(outside.completed, "the steps never completed");

        // onEnding disposes right after the completion, on the transaction thread. The next
        // transaction runs on that same thread only once the first one's task has returned, so
        // when its EMV runs the first one's dispose has happened.
        TestBehavior next = behavior.nextRun();
        terminal.startTransaction(sale());
        awaitOrFail(next.running, "the next transaction never ran");

        assertTrue("the transaction let go of its observer", tx.stepObserverDisposed());
        assertFalse("nothing listens after the end", tx.stepsObserved());
    }

    /** What the screen / the SDK sees is unchanged: every step, in order, then the completion. */
    @Test(timeout = 10_000)
    public void theOutsideSeesEveryStepInOrderThenTheCompletion() throws InterruptedException {
        PosTerminal.Transaction tx = terminal.startTransaction(sale());
        Recorder outside = Recorder.of(tx);
        behavior.release.countDown();
        awaitOrFail(outside.completed, "the steps never completed");

        assertEquals(Arrays.asList(
                        TransactionStep.TRANSACTION_STARTED,
                        TransactionStep.FAILED,
                        TransactionStep.ENDING,
                        TransactionStep.ERROR),
                outside.steps);
    }

    /** A busy terminal refuses the second sale; the running one keeps its observer and ends. */
    @Test(timeout = 10_000)
    public void aRefusedTransactionLeavesTheRunningOneAsItWas() throws InterruptedException {
        PosTerminal.Transaction tx = terminal.startTransaction(sale());
        awaitOrFail(behavior.running, "the EMV never ran");

        try {
            terminal.startTransaction(sale());
            fail("a busy terminal must refuse");
        } catch (TerminalBusyException expected) {
            // refused before begin(): it never subscribed anything
        }

        assertTrue(tx.stepsObserved());
        assertFalse(tx.stepObserverDisposed());
        Recorder outside = Recorder.of(tx);
        behavior.release.countDown();
        awaitOrFail(outside.completed, "the running transaction never ended");
        assertEquals(TransactionStep.ERROR, outside.steps.get(outside.steps.size() - 1));
    }

    /**
     * Single Tap: after a "PIN required" answer the same sale goes again through resendWithPin,
     * never through connectToHost. Mutation check: let sendToBank call connectToHost both times
     * and this fails.
     */
    @Test(timeout = 10_000)
    public void afterPinRequiredTheSaleGoesAgainThroughResendWithPin() throws InterruptedException {
        SingleTapHost host = new SingleTapHost();
        terminal.startTransaction(sale(), host);
        awaitOrFail(behavior.running, "the EMV never ran");

        assertTrue(terminal.sendToBank(sale()).isPinRequired());
        assertTrue(terminal.sendToBank(sale().withOnlinePinBlock("0123456789ABCDEF")).isApproved());

        assertEquals("one first send", 1, host.firstSends.get());
        assertEquals("one resend, with the PIN", 1, host.resends.get());
    }

    private static TransactionConfig sale() {
        return new TransactionConfig(TransactionType.SALE, 1000, EntryMethod.ANY);
    }

    /** Answers the first send "PIN required" and the resend "approved", and counts each. */
    private static final class SingleTapHost implements CommunicationBehavior {
        final AtomicInteger firstSends = new AtomicInteger();
        final AtomicInteger resends = new AtomicInteger();

        @Override
        public Single<AuthResult> connectToHost(TransactionConfig config) {
            firstSends.incrementAndGet();
            return Single.just(AuthResult.pinRequired("65", "PIN required"));
        }

        @Override
        public Single<AuthResult> resendWithPin(TransactionConfig config) {
            resends.incrementAndGet();
            return Single.just(AuthResult.approved("123456", "00", null, null));
        }
    }

    private static void awaitOrFail(CountDownLatch latch, String message)
            throws InterruptedException {
        assertTrue(message, latch.await(5, TimeUnit.SECONDS));
    }

    private static final class Recorder {
        final List<TransactionStep> steps = new CopyOnWriteArrayList<>();
        final CountDownLatch completed = new CountDownLatch(1);

        static Recorder of(PosTerminal.Transaction tx) {
            Recorder r = new Recorder();
            tx.steps().subscribe(e -> r.steps.add(e.getStep()), e -> { }, r.completed::countDown);
            return r;
        }
    }

    private static final class TestTerminal extends PosTerminal {
        TestTerminal(TestBehavior behavior) {
            super(behavior, HostDefaults.approveAlways(), lines -> Completable.complete());
        }
    }

    /** An EMV that runs until the test lets it go, then returns with no outcome. */
    private static final class TestBehavior extends AbstractEmvBehavior {

        volatile CountDownLatch running = new CountDownLatch(1);
        volatile CountDownLatch release = new CountDownLatch(1);

        /** The latches of the next run; the current ones are let go. */
        TestBehavior nextRun() {
            CountDownLatch previous = release;
            running = new CountDownLatch(1);
            release = new CountDownLatch(0);
            previous.countDown();
            return this;
        }

        @Override
        public void run(TransactionConfig config, PosTerminal.Transaction transaction) {
            CountDownLatch release = this.release;
            running.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public void cancelCardSearch() {
        }

        @Override
        protected void onTerminalInitialization(TransactionConfig config) {
        }

        @Override
        protected void onSearchCard(TransactionConfig config, CardPresence card) {
        }

        @Override
        protected void onApplicationSelection(TransactionConfig config, CardPresence card) {
        }

        @Override
        protected int onWaitApplicationSelection(TransactionConfig config, CardPresence card) {
            return 0;
        }

        @Override
        protected int onFinalApplicationSelection(TransactionConfig config, CardPresence card) {
            return 0;
        }

        @Override
        protected void onReadApplicationData(TransactionConfig config, CardPresence card) {
        }

        @Override
        protected void onSetTransactionData(TransactionConfig config, CardPresence card) {
        }

        @Override
        protected void onOfflineDataAuthentication(TransactionConfig config, CardPresence card) {
        }

        @Override
        protected void onProcessRestrictions(TransactionConfig config, CardPresence card) {
        }

        @Override
        protected int onCardholderVerification(TransactionConfig config, CardPresence card) {
            return 0;
        }

        @Override
        protected int onOfflinePinVerification(TransactionConfig config, CardPresence card) {
            return 0;
        }

        @Override
        protected void onTerminalRiskManagement(TransactionConfig config, CardPresence card) {
        }

        @Override
        protected void onTerminalActionAnalysis(TransactionConfig config, CardPresence card) {
        }

        @Override
        protected void onOnlineAuthorization(TransactionConfig config, CardPresence card) {
        }

        @Override
        protected void onIssuerAuthentication(TransactionConfig config, CardPresence card) {
        }

        @Override
        protected void onScriptProcessing(TransactionConfig config, CardPresence card) {
        }

        @Override
        protected Field55 field55() {
            return null;
        }
    }
}
