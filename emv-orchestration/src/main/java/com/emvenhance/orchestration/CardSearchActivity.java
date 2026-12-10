package com.emvenhance.orchestration;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import androidx.annotation.Nullable;
import com.emvenhance.sdk.SdkLog;

/**
 * The card search screen the SDK shows while it reads the card: the amount, the swipe / insert /
 * tap choices, the current step, a retry prompt, and Cancel. Its state comes from
 * {@link CardSearchUi}.
 *
 * <p>It is also the {@link Activity} on top of PAX's {@code ActivityStack} that {@code PaxPinPad}
 * and {@code PaxAppSelectDialog} need to show their dialogs from the transaction thread.
 */
public final class CardSearchActivity extends Activity implements CardSearchUi.Sink {

    private TextView bannerView;
    private View amountCard;
    private TextView amountView;
    private View methodsGroup;
    private TextView retryView;

    static void launch(Context context) {
        SdkLog.d("ui: launching CardSearchActivity");
        Intent intent = new Intent(context, CardSearchActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        context.startActivity(intent);
    }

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
        findViewById(R.id.easylink_cancel_button)
                .setOnClickListener(v -> CardSearchUi.requestCancel());
        CardSearchUi.attach(this);
    }

    private void bindMethodRow(int rowId, String badge, int title, int subtitle) {
        View row = findViewById(rowId);
        ((TextView) row.findViewById(R.id.easylink_method_badge)).setText(badge);
        ((TextView) row.findViewById(R.id.easylink_method_title)).setText(title);
        ((TextView) row.findViewById(R.id.easylink_method_subtitle)).setText(subtitle);
    }

    @Override
    public void onBackPressed() {
        CardSearchUi.requestCancel();
    }

    @Override
    protected void onDestroy() {
        CardSearchUi.detach(this);
        super.onDestroy();
    }

    @Override
    public void render(CardSearchUi.State state) {
        runOnUiThread(() -> {
            if (isFinishing()) {
                return;
            }
            bannerView.setText(state.banner);
            if (state.amount != null) {
                amountView.setText(state.amount);
                amountCard.setVisibility(View.VISIBLE);
            } else {
                amountCard.setVisibility(View.GONE);
            }
            methodsGroup.setVisibility(state.showMethods ? View.VISIBLE : View.GONE);
            retryView.setText(state.retryPrompt != null ? state.retryPrompt : "");
            retryView.setVisibility(state.retryPrompt != null ? View.VISIBLE : View.GONE);
        });
    }

    @Override
    public void dismiss() {
        runOnUiThread(() -> {
            if (!isFinishing()) {
                finish();
            }
        });
    }
}
