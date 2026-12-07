package com.emvenhance.aidl;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import com.emvenhance.R;
import com.emvenhance.sdk.SdkLog;

/**
 * Foreground cardholder prompt Activity launched during an AIDL {@code startTransaction} call.
 *
 * <p>Keeps a real {@link android.app.Activity} on top of PAX's {@code ActivityStack} so
 * {@code PaxPinPad} and {@code PaxAppSelectDialog} can present cardholder dialogs when triggered
 * from a bound background {@link EmvTerminalService}.
 */
public final class AidlTransactionActivity extends AppCompatActivity implements AidlUiHost.UiSink {

    private static final String EXTRA_TITLE = "extra_title";
    private static final String EXTRA_AMOUNT_DISPLAY = "extra_amount_display";
    private static final String EXTRA_STATUS = "extra_status";

    private TextView titleView;
    private TextView amountView;
    private TextView statusView;

    static void launch(Context context, String title, @Nullable String amountDisplay,
            String status) {
        SdkLog.d("ui: launching AidlTransactionActivity (" + title + ")");
        Intent intent = new Intent(context, AidlTransactionActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra(EXTRA_TITLE, title);
        intent.putExtra(EXTRA_AMOUNT_DISPLAY, amountDisplay);
        intent.putExtra(EXTRA_STATUS, status);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_aidl_transaction);
        titleView = findViewById(R.id.aidlTitleText);
        amountView = findViewById(R.id.aidlAmountText);
        statusView = findViewById(R.id.aidlStatusText);
        findViewById(R.id.aidlCancelButton).setOnClickListener(v -> AidlUiHost.requestCancel());

        applyIntent(getIntent());
        AidlUiHost.attach(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyIntent(intent);
    }

    private void applyIntent(@Nullable Intent intent) {
        if (intent == null) {
            return;
        }
        String title = intent.getStringExtra(EXTRA_TITLE);
        String amount = intent.getStringExtra(EXTRA_AMOUNT_DISPLAY);
        String status = intent.getStringExtra(EXTRA_STATUS);
        if (title != null) {
            titleView.setText(title);
        }
        if (amount != null && !amount.isEmpty()) {
            amountView.setText(amount);
            amountView.setVisibility(View.VISIBLE);
        } else {
            amountView.setVisibility(View.GONE);
        }
        if (status != null) {
            statusView.setText(status);
        }
    }

    @Override
    public void onBackPressed() {
        AidlUiHost.requestCancel();
    }

    @Override
    protected void onDestroy() {
        AidlUiHost.detach(this);
        super.onDestroy();
    }

    @Override
    public void updateStatus(String title, String message) {
        runOnUiThread(() -> {
            if (!isFinishing()) {
                titleView.setText(title);
                statusView.setText(message);
            }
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
