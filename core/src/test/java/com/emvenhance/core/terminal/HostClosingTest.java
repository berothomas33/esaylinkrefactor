package com.emvenhance.core.terminal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.emvenhance.core.card.CardPresence;
import com.emvenhance.core.card.EntryMethod;
import com.emvenhance.core.emv.Field55;
import com.emvenhance.core.host.AuthResult;
import com.emvenhance.core.host.CommunicationBehavior;
import com.emvenhance.core.host.HostClosing;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionStep;
import com.emvenhance.core.transaction.TransactionType;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Single;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

/**
 * Who closes at the host. With a {@link HostClosing} (the demo APK's :network) the transaction
 * acknowledges or reverses what the host approved; without one (the SDK, whose host app closes its
 * own requests) it sends nothing and shows no closing step. The EMV here goes online once, at
 * TERMINAL_INITIALIZATION, then reports the card's decision (or none).
 */
public class HostClosingTest {

    private static final AuthResult HOST_APPROVED = AuthResult.approved("123456", "00", null, null);

    /** Mutation check: in closeLast, never call closeAtHost and this fails. */
    @Test(timeout = 10_000)
    public void aSaleTheHostAndTheCardApprovedIsAcknowledged() throws InterruptedException {
        Bank bank = new Bank(HOST_APPROVED);
        Run run = Run.of(CardSays.APPROVED, bank, bank);

        assertEquals(1, bank.acknowledged.size());
        assertTrue(bank.reversed.isEmpty());
        assertEquals("the acknowledgement is for the request that went online",
                bank.sentIds.get(0), bank.acknowledged.get(0));
        assertTrue(run.steps.contains(TransactionStep.ACKNOWLEDGING));
        assertTrue(run.steps.contains(TransactionStep.CLOSING_COMPLETED));
        assertEquals(TransactionStep.COMPLETED, run.last());
    }

    /** Mutation check: close the DECLINED case with ACKNOWLEDGING and this fails. */
    @Test(timeout = 10_000)
    public void aHostApprovalTheCardDeclinedIsReversed() throws InterruptedException {
        Bank bank = new Bank(HOST_APPROVED);
        Run run = Run.of(CardSays.DECLINED, bank, bank);

        assertTrue(bank.acknowledged.isEmpty());
        assertEquals(1, bank.reversed.size());
        assertTrue(run.steps.contains(TransactionStep.REVERSING));
    }

    /** Mutation check: in onEnding, drop the reversal loop and this fails. */
    @Test(timeout = 10_000)
    public void aRequestWithNoUsableAnswerIsReversedAtTheEnd() throws InterruptedException {
        Bank bank = new Bank(AuthResult.failed("Online failed: the host didn't answer in time"));
        Run run = Run.of(CardSays.NOTHING, bank, bank);

        assertTrue(bank.acknowledged.isEmpty());
        assertEquals(1, bank.reversed.size());
        assertEquals(TransactionStep.ERROR, run.last());
    }

    /** Mutation check: remove the isNotSent check in needsReversal and this fails. */
    @Test(timeout = 10_000)
    public void aRequestTheHostNeverGotIsNotReversed() throws InterruptedException {
        Bank bank = new Bank(AuthResult.notSent("Token refresh: no connection"));
        Run.of(CardSays.NOTHING, bank, bank);

        assertTrue(bank.acknowledged.isEmpty());
        assertTrue(bank.reversed.isEmpty());
    }

    @Test(timeout = 10_000)
    public void aHostDeclineIsNeitherAcknowledgedNorReversed() throws InterruptedException {
        Bank bank = new Bank(AuthResult.declined("51", "Insufficient funds"));
        Run.of(CardSays.DECLINED, bank, bank);

        assertTrue(bank.acknowledged.isEmpty());
        assertTrue(bank.reversed.isEmpty());
    }

    /**
     * The SDK's way: the two-argument startTransaction gives no closing, even when the bank it is
     * given could close (as :network's can). Mutation check: let startTransaction(config, comm)
     * take the bank as the closing (e.g. {@code comm instanceof HostClosing}) and this fails.
     */
    @Test(timeout = 10_000)
    public void withoutAHostClosingNothingIsSentAndNoClosingStepIsShown()
            throws InterruptedException {
        Bank bank = new Bank(HOST_APPROVED);
        Run approved = Run.of(CardSays.APPROVED, bank, null);
        Run declined = Run.of(CardSays.DECLINED, bank, null);
        Run failed = Run.of(CardSays.NOTHING, new Bank(AuthResult.failed("no answer")), null);

        assertTrue(bank.acknowledged.isEmpty());
        assertTrue(bank.reversed.isEmpty());
        for (Run run : new Run[] {approved, declined, failed}) {
            assertFalse(run.steps.contains(TransactionStep.ACKNOWLEDGING));
            assertFalse(run.steps.contains(TransactionStep.REVERSING));
            assertFalse(run.steps.contains(TransactionStep.CLOSING_COMPLETED));
        }
        assertEquals(TransactionStep.COMPLETED, approved.last());
    }

    // ---------------------------------------------------------------------------------------

    private enum CardSays { APPROVED, DECLINED, NOTHING }

    /** One sale on a fresh terminal, to its end. closing == null: the two-argument start. */
    private static final class Run {
        final List<TransactionStep> steps = new CopyOnWriteArrayList<>();
        final CountDownLatch completed = new CountDownLatch(1);

        static Run of(CardSays card, Bank bank, HostClosing closing) throws InterruptedException {
            TestTerminal terminal = new TestTerminal(new OnlineOnce(card));
            TransactionConfig sale = new TransactionConfig(TransactionType.SALE, 1000, EntryMethod.ANY);
            PosTerminal.Transaction tx = closing == null
                    ? terminal.startTransaction(sale, bank)
                    : terminal.startTransaction(sale, bank, closing);
            Run run = new Run();
            tx.steps().subscribe(e -> run.steps.add(e.getStep()), e -> { }, run.completed::countDown);
            assertTrue("the sale never ended", run.completed.await(5, TimeUnit.SECONDS));
            return run;
        }

        TransactionStep last() {
            return steps.get(steps.size() - 1);
        }
    }

    /** A bank that answers every sale the same way and records what it is asked to close. */
    private static final class Bank implements CommunicationBehavior, HostClosing {
        final AuthResult answer;
        final List<String> sentIds = new CopyOnWriteArrayList<>();
        final List<String> acknowledged = new CopyOnWriteArrayList<>();
        final List<String> reversed = new CopyOnWriteArrayList<>();

        Bank(AuthResult answer) {
            this.answer = answer;
        }

        @Override
        public Single<AuthResult> connectToHost(TransactionConfig config) {
            sentIds.add(config.getAsyncRequestId());
            return Single.just(answer);
        }

        @Override
        public Completable acknowledge(TransactionConfig sent) {
            return Completable.fromAction(() -> acknowledged.add(sent.getAsyncRequestId()));
        }

        @Override
        public Completable reverse(TransactionConfig sent) {
            return Completable.fromAction(() -> reversed.add(sent.getAsyncRequestId()));
        }
    }

    private static final class TestTerminal extends PosTerminal {
        TestTerminal(AbstractEmvBehavior behavior) {
            super(behavior, config -> Single.error(new IllegalStateException("no default bank")),
                    lines -> Completable.complete());
        }
    }

    /** Goes online at TERMINAL_INITIALIZATION, then reports what the card says. */
    private static final class OnlineOnce extends AbstractEmvBehavior {
        private final CardSays card;

        OnlineOnce(CardSays card) {
            this.card = card;
        }

        @Override
        protected void onTerminalInitialization(TransactionConfig config) {
            askTheBank();
            if (card == CardSays.APPROVED) {
                finishApproved("card approved (TC)");
            } else if (card == CardSays.DECLINED) {
                finishDeclined("card declined (AAC)");
            }
        }

        @Override
        public void cancelCardSearch() {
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
