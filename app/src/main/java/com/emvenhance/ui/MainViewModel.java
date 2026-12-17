package com.emvenhance.ui;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import com.emvenhance.EmvEnhanceApp;
import com.emvenhance.core.emv.ApduTrace;
import com.emvenhance.core.terminal.PosTerminal;
import com.emvenhance.core.transaction.TransactionStep;
import com.emvenhance.core.transaction.TransactionStepEvent;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.sale.SaleFlow;
import com.emvenhance.sale.SaleResult;
import com.emvenhance.sdk.EmvSdkHost;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * One sale through the EMV SDK ({@link SaleFlow}). The card part is the SDK's, on its own card
 * search screen; this keeps what the sale screen shows: where the sale is, how it ended, the
 * card's outcome details, and the APDU trace.
 */
public class MainViewModel extends ViewModel {

    private final PosTerminal terminal;
    private final SaleFlow sale;
    private final CompositeDisposable disposables = new CompositeDisposable();

    private final MutableLiveData<String> status = new MutableLiveData<>();
    private final MutableLiveData<SaleResult> result = new MutableLiveData<>();
    private final MutableLiveData<TransactionStepEvent> cardOutcome = new MutableLiveData<>();
    private final MutableLiveData<String> apduTrace;
    private boolean running;

    public MainViewModel(@NonNull EmvEnhanceApp app) {
        this.terminal = app.getTerminal();
        this.sale = new SaleFlow(app.getTerminalClient(), app.bank(), new SaleFlow.Listener() {
            @Override
            public void onStatus(@NonNull String message) {
                status.setValue(message);
            }

            @Override
            public void onResult(@NonNull SaleResult saleResult) {
                running = false;
                result.setValue(saleResult);
            }
        });

        // The card's own outcome (TVR, TAC / IAC denial, ICC data): the APPROVED or DECLINED step
        // of the SDK's transactions. A Single Tap sale has two; the last one wins.
        disposables.add(EmvSdkHost.transactions(app)
                .flatMap(PosTerminal.Transaction::steps)
                .filter(e -> e.getStep() == TransactionStep.APPROVED
                        || e.getStep() == TransactionStep.DECLINED)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(cardOutcome::setValue));

        ApduTrace trace = terminal.apduTrace();
        this.apduTrace = new MutableLiveData<>(trace.text());
        disposables.add(trace.changes()
                .throttleLatest(250, TimeUnit.MILLISECONDS, true)
                .map(version -> trace.text())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(apduTrace::setValue));
    }

    public LiveData<String> getStatus() {
        return status;
    }

    /** How the sale ended; null while it runs. */
    public LiveData<SaleResult> getResult() {
        return result;
    }

    /** The card's APPROVED / DECLINED step; null until there is one. */
    public LiveData<TransactionStepEvent> getCardOutcome() {
        return cardOutcome;
    }

    public LiveData<String> getApduTrace() {
        return apduTrace;
    }

    public List<String> getApduTracePrintLines(int width) {
        return terminal.apduTrace().wrapped(width);
    }

    /** From {@link #sale} until its result. */
    public boolean isRunning() {
        return running;
    }

    public void sale(TransactionType type, long amountMinor, @Nullable String referenceNumber) {
        running = true;
        result.setValue(null);
        cardOutcome.setValue(null);
        sale.start(type, amountMinor, referenceNumber);
    }

    public void printReceipt(List<String> lines) {
        terminal.printReceipt(lines);
    }

    public void setApduLoggingEnabled(boolean enabled) {
        terminal.apduTrace().setEnabled(enabled);
    }

    public boolean isApduLoggingEnabled() {
        return terminal.apduTrace().isEnabled();
    }

    @Override
    protected void onCleared() {
        sale.cancel();
        sale.dispose();
        disposables.clear();
        super.onCleared();
    }
}
