package com.emvenhance.orchestration;

import androidx.annotation.Nullable;
import com.emvenhance.core.transaction.TransactionStep;
import com.emvenhance.core.transaction.TransactionStepEvent;
import java.lang.ref.WeakReference;

/**
 * Process-local bridge between {@link InProcessTerminalClient} and {@link CardSearchActivity}.
 *
 * <p>The transaction's steps arrive here on the transaction thread; the screen may not exist yet
 * (it is started from {@code startTransaction}) or may already be gone. So the last state is kept
 * and handed to the screen when it attaches, and a screen that attaches after the end closes at
 * once.
 */
final class CardSearchUi {

    /** What the card search screen shows. Immutable: built here, drawn on the UI thread. */
    static final class State {
        /** The current step, e.g. "Waiting for card", "Reading card". */
        final String banner;
        /** The amount, formatted; {@code null} hides the amount card (Single Tap PIN). */
        @Nullable
        final String amount;
        /** The swipe / insert / tap choices: shown only while no card is detected. */
        final boolean showMethods;
        /** Why the card has to be presented again; {@code null} on a first search. */
        @Nullable
        final String retryPrompt;

        State(String banner, @Nullable String amount, boolean showMethods,
                @Nullable String retryPrompt) {
            this.banner = banner;
            this.amount = amount;
            this.showMethods = showMethods;
            this.retryPrompt = retryPrompt;
        }
    }

    interface Sink {
        void render(State state);

        void dismiss();
    }

    private static final Object LOCK = new Object();
    @Nullable
    private static WeakReference<Sink> sinkRef;
    @Nullable
    private static Runnable cancelAction;
    private static State state = new State("", null, true, null);
    private static boolean finished;

    private CardSearchUi() {
    }

    /** A new transaction: fresh state, its cancel action. */
    static void begin(@Nullable String amount, String banner, Runnable onCancel) {
        Sink sink;
        State shown;
        synchronized (LOCK) {
            finished = false;
            cancelAction = onCancel;
            state = new State(banner, amount, true, null);
            shown = state;
            sink = sinkRef != null ? sinkRef.get() : null;
        }
        if (sink != null) {
            sink.render(shown);
        }
    }

    /** One step of the running transaction. Ignored once the screen was closed. */
    static void onStep(TransactionStepEvent event) {
        TransactionStep step = event.getStep();
        boolean choosing = step == TransactionStep.IDLE
                || step == TransactionStep.TRANSACTION_STARTED
                || step == TransactionStep.WAITING_FOR_CARD;
        Sink sink;
        State shown;
        synchronized (LOCK) {
            if (finished) {
                return;
            }
            String retry = null;
            if (step == TransactionStep.WAITING_FOR_CARD) {
                Object prompt = event.get(TransactionStepEvent.KEY_RETRY_PROMPT);
                retry = prompt != null ? prompt.toString() : null;
            } else if (choosing) {
                retry = state.retryPrompt;
            }
            String message = event.getMessage();
            String banner = message != null && !message.isEmpty() ? message : step.getLabel();
            state = new State(banner, state.amount, choosing, retry);
            shown = state;
            sink = sinkRef != null ? sinkRef.get() : null;
        }
        if (sink != null) {
            sink.render(shown);
        }
    }

    /** The card part is over (data handed to the host, failed or cancelled): close the screen. */
    static void finish() {
        Sink sink;
        synchronized (LOCK) {
            finished = true;
            cancelAction = null;
            sink = sinkRef != null ? sinkRef.get() : null;
        }
        if (sink != null) {
            sink.dismiss();
        }
    }

    static void attach(Sink sink) {
        boolean close;
        State shown;
        synchronized (LOCK) {
            sinkRef = new WeakReference<>(sink);
            close = finished;
            shown = state;
        }
        if (close) {
            sink.dismiss();
        } else {
            sink.render(shown);
        }
    }

    static void detach(Sink sink) {
        synchronized (LOCK) {
            if (sinkRef != null && sinkRef.get() == sink) {
                sinkRef = null;
            }
        }
    }

    static void requestCancel() {
        Runnable action;
        synchronized (LOCK) {
            action = cancelAction;
        }
        if (action != null) {
            action.run();
        }
    }
}
