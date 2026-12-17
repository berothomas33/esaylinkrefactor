package com.emvenhance.sdk.internal;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import androidx.annotation.Nullable;
import com.emvenhance.core.transaction.TransactionStep;
import com.emvenhance.core.transaction.TransactionStepEvent;
import com.emvenhance.sdk.R;
import com.emvenhance.sdk.SdkLog;
import java.lang.ref.WeakReference;

/**
 * The card search screen the SDK shows while it reads the card: the amount, the swipe / insert /
 * tap choices, the current step, a retry prompt, and Cancel.
 *
 * <p>It is also the {@link Activity} on top of PAX's {@code ActivityStack} that {@code PaxPinPad}
 * and {@code PaxAppSelectDialog} need to show their dialogs from the transaction thread, so the
 * host app does not have to provide a screen for the PIN pad or the application list.
 *
 * <p>The static half is the screen's state. The transaction's steps arrive on the transaction
 * thread and the screen may not exist yet (it is started from {@code startTransaction}) or may
 * already be gone, so the last state is kept here and handed to the screen when it opens, and a
 * screen that opens after the end closes at once.
 */
public final class CardSearchActivity extends Activity {

    /** What the screen shows. Immutable: built on the transaction thread, drawn on the UI thread. */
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

    private static final Object LOCK = new Object();
    @Nullable
    private static WeakReference<CardSearchActivity> shownRef;
    @Nullable
    private static Runnable cancelAction;
    private static State state = new State("", null, true, null);
    private static boolean finished;

    private TextView bannerView;
    private View amountCard;
    private TextView amountView;
    private View methodsGroup;
    private TextView retryView;

    // ---- driven by EmvTerminalClient --------------------------------------------------------

    /** A new transaction: fresh state, its cancel action, and the screen opened. */
    public static void begin(Context context, @Nullable String amount, String banner,
            Runnable onCancel) {
        CardSearchActivity shown;
        State current;
        synchronized (LOCK) {
            finished = false;
            cancelAction = onCancel;
            state = new State(banner, amount, true, null);
            current = state;
            shown = shownRef != null ? shownRef.get() : null;
        }
        if (shown != null) {
            shown.render(current);
        }
        SdkLog.i("2.3", "card search screen: opening (amount=" + amount + ", " + banner + ")");
        Intent intent = new Intent(context, CardSearchActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        context.startActivity(intent);
    }

    /** One step of the running transaction. Ignored once the screen was closed. */
    public static void onStep(TransactionStepEvent event) {
        TransactionStep step = event.getStep();
        boolean choosing = step == TransactionStep.IDLE
                || step == TransactionStep.TRANSACTION_STARTED
                || step == TransactionStep.WAITING_FOR_CARD;
        CardSearchActivity shown;
        State current;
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
            current = state;
            shown = shownRef != null ? shownRef.get() : null;
        }
        if (shown != null) {
            shown.render(current);
        }
    }

    /** The card part is over (data handed to the host, failed or cancelled): close the screen. */
    public static void close() {
        SdkLog.d("2.3", "card search screen: closing");
        CardSearchActivity shown;
        synchronized (LOCK) {
            finished = true;
            cancelAction = null;
            shown = shownRef != null ? shownRef.get() : null;
        }
        if (shown != null) {
            shown.dismiss();
        }
    }

    private static void requestCancel() {
        SdkLog.i("C", "card search screen: Cancel pressed by the cardholder");
        Runnable action;
        synchronized (LOCK) {
            action = cancelAction;
        }
        if (action != null) {
            action.run();
        }
    }

    // ---- the screen ------------------------------------------------------------------------

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.easylink_activity_card_search);
        bannerView = findViewById(R.id.easylink_step_banner);
        amountCard = findViewById(R.id.easylink_amount_card);
        amountView = findViewById(R.id.easylink_amount_text);
        methodsGroup = findViewById(R.id.easylink_methods_group);
        retryView = findViewById(R.id.easylink_retry_prompt);
        bindMethodRow(R.id.easylink_row_magstripe, "MAG",
                R.string.easylink_method_magstripe_title,
                R.string.easylink_method_magstripe_subtitle);
        bindMethodRow(R.id.easylink_row_chip, "CHIP",
                R.string.easylink_method_chip_title,
                R.string.easylink_method_chip_subtitle);
        bindMethodRow(R.id.easylink_row_contactless, "NFC",
                R.string.easylink_method_contactless_title,
                R.string.easylink_method_contactless_subtitle);
        findViewById(R.id.easylink_cancel_button).setOnClickListener(v -> requestCancel());

        SdkLog.d("2.3", "card search screen: shown");
        boolean close;
        State current;
        synchronized (LOCK) {
            shownRef = new WeakReference<>(this);
            close = finished;
            current = state;
        }
        if (close) {
            dismiss();
        } else {
            render(current);
        }
    }

    private void bindMethodRow(int rowId, String badge, int title, int subtitle) {
        View row = findViewById(rowId);
        ((TextView) row.findViewById(R.id.easylink_method_badge)).setText(badge);
        ((TextView) row.findViewById(R.id.easylink_method_title)).setText(title);
        ((TextView) row.findViewById(R.id.easylink_method_subtitle)).setText(subtitle);
    }

    @Override
    public void onBackPressed() {
        requestCancel();
    }

    @Override
    protected void onDestroy() {
        synchronized (LOCK) {
            if (shownRef != null && shownRef.get() == this) {
                shownRef = null;
            }
        }
        super.onDestroy();
    }

    private void render(State current) {
        runOnUiThread(() -> {
            if (isFinishing()) {
                return;
            }
            bannerView.setText(current.banner);
            if (current.amount != null) {
                amountView.setText(current.amount);
                amountCard.setVisibility(View.VISIBLE);
            } else {
                amountCard.setVisibility(View.GONE);
            }
            methodsGroup.setVisibility(current.showMethods ? View.VISIBLE : View.GONE);
            retryView.setText(current.retryPrompt != null ? current.retryPrompt : "");
            retryView.setVisibility(current.retryPrompt != null ? View.VISIBLE : View.GONE);
        });
    }

    private void dismiss() {
        runOnUiThread(() -> {
            if (!isFinishing()) {
                finish();
            }
        });
    }
}
