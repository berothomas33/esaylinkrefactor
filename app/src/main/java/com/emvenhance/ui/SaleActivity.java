package com.emvenhance.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import com.emvenhance.EmvEnhanceApp;
import com.emvenhance.R;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.sale.SaleFlow;
import com.emvenhance.sale.SaleResult;
import java.util.Locale;

/**
 * Runs one payment through the EMV SDK and the bank, then shows the result. The SDK puts its own
 * card screen on top while it reads the card; this screen shows the bank steps and the outcome.
 *
 * <p>Declared with configChanges in the manifest, so a rotation does not restart the sale.
 */
public class SaleActivity extends AppCompatActivity implements SaleFlow.Listener {

    private static final String EXTRA_TYPE = "type";
    private static final String EXTRA_AMOUNT_MINOR = "amountMinor";
    private static final String EXTRA_REFERENCE = "reference";

    private SaleFlow flow;
    private boolean finished;
    private View progress;
    private TextView status;
    private TextView headline;
    private TextView details;
    private View btnDone;

    public static Intent intent(Context context, TransactionType type, long amountMinor,
            @Nullable String referenceNumber) {
        return new Intent(context, SaleActivity.class)
                .putExtra(EXTRA_TYPE, type.name())
                .putExtra(EXTRA_AMOUNT_MINOR, amountMinor)
                .putExtra(EXTRA_REFERENCE, referenceNumber);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sale);

        TransactionType type = TransactionType.valueOf(getIntent().getStringExtra(EXTRA_TYPE));
        long amountMinor = getIntent().getLongExtra(EXTRA_AMOUNT_MINOR, 0);
        String reference = getIntent().getStringExtra(EXTRA_REFERENCE);

        setTitle(type.getLabel());
        ((TextView) findViewById(R.id.saleTitle)).setText(type.getLabel());
        ((TextView) findViewById(R.id.saleAmount)).setText(
                String.format(Locale.US, "%.2f EGP", amountMinor / 100.0));
        progress = findViewById(R.id.saleProgress);
        status = findViewById(R.id.saleStatus);
        headline = findViewById(R.id.saleHeadline);
        details = findViewById(R.id.saleDetails);
        btnDone = findViewById(R.id.btnSaleDone);
        btnDone.setOnClickListener(v -> finish());

        if (savedInstanceState != null) {
            // The process came back after Android killed it: the old sale's state is gone.
            onResult(SaleResult.failed(
                    "The app was restarted during the sale; check the bank for its status", null));
            return;
        }
        flow = new SaleFlow(this, ((EmvEnhanceApp) getApplication()).bank(), this);
        flow.start(type, amountMinor, reference);
    }

    @Override
    public void onStatus(@NonNull String message) {
        if (!finished) {
            status.setText(message);
        }
    }

    @Override
    public void onResult(@NonNull SaleResult result) {
        finished = true;
        progress.setVisibility(View.GONE);
        status.setVisibility(View.GONE);
        headline.setText(result.headline);
        headline.setTextColor(getColor(result.outcome == SaleResult.Outcome.APPROVED
                ? R.color.sale_approved : R.color.sale_not_approved));
        headline.setVisibility(View.VISIBLE);
        details.setText(detailsOf(result));
        details.setVisibility(details.getText().length() > 0 ? View.VISIBLE : View.GONE);
        btnDone.setVisibility(View.VISIBLE);
    }

    private static String detailsOf(SaleResult result) {
        StringBuilder sb = new StringBuilder();
        line(sb, "Message", result.message);
        line(sb, "Response code", result.responseCode);
        line(sb, "Auth code", result.authCode);
        line(sb, "Card", result.maskedPan);
        line(sb, "Bank closing", result.closing);
        return sb.toString().trim();
    }

    private static void line(StringBuilder sb, String label, @Nullable String value) {
        if (value != null && !value.isEmpty()) {
            sb.append(label).append(": ").append(value).append('\n');
        }
    }

    @Override
    public void onBackPressed() {
        // While the sale runs, the SDK's card screen owns Cancel; leaving here would lose the
        // bank's answer and the acknowledgement / reversal.
        if (finished) {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (flow != null && isFinishing()) {
            flow.dispose();
        }
        super.onDestroy();
    }
}
