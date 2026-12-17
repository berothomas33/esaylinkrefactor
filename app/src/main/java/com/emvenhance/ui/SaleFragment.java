package com.emvenhance.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import com.emvenhance.BuildConfig;
import com.emvenhance.EmvEnhanceApp;
import com.emvenhance.R;
import com.emvenhance.core.transaction.TransactionStepEvent;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.sale.SaleResult;
import com.google.android.material.checkbox.MaterialCheckBox;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One sale. The card part is not here: the SDK shows its own card search screen on top of this
 * one (with the PIN pad and the application list over it) and cancels from there. This screen
 * follows the rest of the sale and shows how it ended.
 */
public class SaleFragment extends Fragment {

    private static final String ARG_TRANSACTION_TYPE = "transactionType";
    private static final String ARG_AMOUNT_MINOR = "amountMinor";
    private static final String ARG_REFERENCE_NUMBER = "referenceNumber";

    private static final int PRINT_WIDTH = 32;

    public static SaleFragment newInstance(TransactionType type, long amountMinor,
            @Nullable String referenceNumber) {
        Bundle args = new Bundle();
        args.putString(ARG_TRANSACTION_TYPE, type.name());
        args.putLong(ARG_AMOUNT_MINOR, amountMinor);
        args.putString(ARG_REFERENCE_NUMBER, referenceNumber);
        SaleFragment fragment = new SaleFragment();
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_sale, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        Bundle args = requireArguments();
        TransactionType type = TransactionType.valueOf(
                args.getString(ARG_TRANSACTION_TYPE, TransactionType.SALE.name()));
        long amountMinor = args.getLong(ARG_AMOUNT_MINOR, 0);
        String referenceNumber = args.getString(ARG_REFERENCE_NUMBER);

        MainViewModel viewModel = new ViewModelProvider(requireActivity(),
                new MainViewModelFactory((EmvEnhanceApp) requireActivity().getApplication()))
                .get(MainViewModel.class);

        ((TextView) view.findViewById(R.id.amountText)).setText(formatAmount(amountMinor));

        TextView banner = view.findViewById(R.id.emvStepBanner);
        viewModel.getStatus().observe(getViewLifecycleOwner(), message -> {
            if (message != null && viewModel.getResult().getValue() == null) {
                banner.setText(message);
            }
        });

        // A sale is not left half way: the card part cancels from the SDK's screen, and once the
        // card is read the sale runs to its end (bank, card, acknowledgement or reversal).
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(),
                new OnBackPressedCallback(true) {
                    @Override
                    public void handleOnBackPressed() {
                        if (viewModel.isRunning()) {
                            Toast.makeText(requireContext(), R.string.sale_running,
                                    Toast.LENGTH_SHORT).show();
                        } else {
                            requireActivity().finish();
                        }
                    }
                });

        View outcomeGroup = view.findViewById(R.id.outcomeGroup);
        view.findViewById(R.id.btnOutcomeDone).setOnClickListener(v -> requireActivity().finish());
        view.findViewById(R.id.btnOutcomeRetry).setOnClickListener(v -> {
            outcomeGroup.setVisibility(View.GONE);
            viewModel.sale(type, amountMinor, referenceNumber);
        });

        bindKvRow(view, R.id.rowPan, getString(R.string.label_pan_result));
        bindKvRow(view, R.id.rowTvr, getString(R.string.label_tvr));
        bindKvRow(view, R.id.rowTacDenial, getString(R.string.label_tac_denial));
        bindKvRow(view, R.id.rowIacDenial, getString(R.string.label_iac_denial));
        bindKvRow(view, R.id.rowIccData, getString(R.string.label_icc_data));
        bindKvRow(view, R.id.rowClosing, getString(R.string.label_closing));

        bindApduTrace(view, viewModel);

        View resultGroup = view.findViewById(R.id.resultGroup);
        view.findViewById(R.id.btnPrintResult).setOnClickListener(v -> {
            List<String> lines = buildResultLines(view);
            List<String> trace = viewModel.getApduTracePrintLines(PRINT_WIDTH);
            if (!trace.isEmpty()) {
                lines.add("");
                lines.addAll(trace);
            }
            viewModel.printReceipt(lines);
            Toast.makeText(requireContext(), R.string.result_printed, Toast.LENGTH_SHORT).show();
        });

        viewModel.getCardOutcome().observe(getViewLifecycleOwner(), event -> {
            setKvValue(view, R.id.rowPan, value(event, TransactionStepEvent.KEY_PAN));
            setKvValue(view, R.id.rowTvr, value(event, TransactionStepEvent.KEY_TVR));
            setKvValue(view, R.id.rowTacDenial, value(event, TransactionStepEvent.KEY_TAC_DENIAL));
            setKvValue(view, R.id.rowIacDenial, value(event, TransactionStepEvent.KEY_IAC_DENIAL));
            setKvValue(view, R.id.rowIccData, value(event, TransactionStepEvent.KEY_ICC_DATA));
        });

        viewModel.getResult().observe(getViewLifecycleOwner(), result -> {
            if (result == null) {
                outcomeGroup.setVisibility(View.GONE);
                resultGroup.setVisibility(View.GONE);
                return;
            }
            showOutcome(view, titleOf(result.outcome), result.isApproved(), result.reason);
            setKvValue(view, R.id.rowClosing, result.closing);
            resultGroup.setVisibility(View.VISIBLE);
        });

        if (savedInstanceState == null) {
            viewModel.sale(type, amountMinor, referenceNumber);
        }
    }

    @StringRes
    private static int titleOf(SaleResult.Outcome outcome) {
        switch (outcome) {
            case APPROVED:
                return R.string.outcome_approved;
            case BANK_DECLINED:
                return R.string.outcome_bank_declined;
            case CARD_DECLINED:
                return R.string.outcome_card_declined;
            case CANCELLED:
                return R.string.outcome_cancelled;
            case TERMINAL_BUSY:
                return R.string.outcome_terminal_busy;
            case FAILED:
            default:
                return R.string.outcome_failed;
        }
    }

    private void bindApduTrace(View view, MainViewModel viewModel) {
        View group = view.findViewById(R.id.apduTraceGroup);
        if (!BuildConfig.DEBUG) {
            group.setVisibility(View.GONE);
            return;
        }

        MaterialCheckBox chkApduLog = view.findViewById(R.id.chkApduLog);
        chkApduLog.setChecked(viewModel.isApduLoggingEnabled());
        chkApduLog.setOnCheckedChangeListener((btn, checked) ->
                viewModel.setApduLoggingEnabled(checked));

        EditText traceText = view.findViewById(R.id.apduTraceText);
        traceText.setShowSoftInputOnFocus(false);
        viewModel.getApduTrace().observe(getViewLifecycleOwner(), traceText::setText);

        view.findViewById(R.id.btnCopyApdu).setOnClickListener(v -> {
            String trace = traceText.getText().toString();
            if (trace.isEmpty()) {
                Toast.makeText(requireContext(), R.string.apdu_trace_nothing, Toast.LENGTH_SHORT).show();
                return;
            }
            ClipboardManager clipboard =
                    (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("APDU trace", trace));
            Toast.makeText(requireContext(), R.string.apdu_trace_copied, Toast.LENGTH_SHORT).show();
        });

        view.findViewById(R.id.btnPrintApdu).setOnClickListener(v -> {
            List<String> trace = viewModel.getApduTracePrintLines(PRINT_WIDTH);
            if (trace.isEmpty()) {
                Toast.makeText(requireContext(), R.string.apdu_trace_nothing, Toast.LENGTH_SHORT).show();
                return;
            }
            viewModel.printReceipt(trace);
            Toast.makeText(requireContext(), R.string.result_printed, Toast.LENGTH_SHORT).show();
        });
    }

    private static void showOutcome(View view, @StringRes int title, boolean approved,
            @Nullable String reason) {
        View group = view.findViewById(R.id.outcomeGroup);
        group.setBackgroundColor(approved ? 0xFF2E7D32 : 0xFFC62828);
        ((TextView) view.findViewById(R.id.outcomeTitle)).setText(title);
        TextView reasonText = view.findViewById(R.id.outcomeReason);
        reasonText.setText(reason != null ? reason : "");
        reasonText.setVisibility(reason != null ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.btnOutcomeRetry).setVisibility(approved ? View.GONE : View.VISIBLE);
        group.setVisibility(View.VISIBLE);

        TextView banner = view.findViewById(R.id.emvStepBanner);
        banner.setText(title);
    }

    @Nullable
    private static String value(@Nullable TransactionStepEvent event, String key) {
        return event != null ? event.getString(key) : null;
    }

    private static void bindKvRow(View parent, int rowId, String label) {
        ((TextView) parent.findViewById(rowId).findViewById(R.id.kvLabel)).setText(label);
    }

    private static void setKvValue(View parent, int rowId, @Nullable String value) {
        ((TextView) parent.findViewById(rowId).findViewById(R.id.kvValue)).setText(value);
    }

    private static List<String> buildResultLines(View view) {
        List<String> lines = new ArrayList<>();
        lines.add(kvLine(view, R.id.rowPan));
        lines.add(kvLine(view, R.id.rowTvr));
        lines.add(kvLine(view, R.id.rowTacDenial));
        lines.add(kvLine(view, R.id.rowIacDenial));
        lines.add(kvLine(view, R.id.rowIccData));
        lines.add(kvLine(view, R.id.rowClosing));
        return lines;
    }

    private static String kvLine(View parent, int rowId) {
        View row = parent.findViewById(rowId);
        String label = ((TextView) row.findViewById(R.id.kvLabel)).getText().toString();
        String value = ((TextView) row.findViewById(R.id.kvValue)).getText().toString();
        return label + ": " + value;
    }

    private static String formatAmount(long amountMinor) {
        NumberFormat format = NumberFormat.getNumberInstance(Locale.US);
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        return format.format(amountMinor / 100.0);
    }
}
