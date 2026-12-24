package com.emvenhance.ui;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import com.emvenhance.core.card.EntryMethod;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.core.emv.EmvStepEvent;
import com.emvenhance.core.terminal.PosTerminal;
import com.emvenhance.network.SaleCommunicationBehavior;
import com.emvenhance.core.terminal.TerminalBusyException;
import com.emvenhance.core.emv.ApduTrace;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.disposables.Disposable;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class MainViewModel extends ViewModel {

    private final PosTerminal terminal;
    private final SaleCommunicationBehavior bank;
    private final CompositeDisposable disposables = new CompositeDisposable();
    private Disposable emvStepsOfTrx = Disposable.disposed();

    private final MutableLiveData<Event<EmvStepEvent>> emvStep = new MutableLiveData<>();
    private final MutableLiveData<String> apduTrace;
    private final MutableLiveData<Event<Boolean>> terminalBusy = new MutableLiveData<>();

    private final MutableLiveData<PosTerminal.Transaction> transaction = new MutableLiveData<>();

    public MainViewModel(@NonNull PosTerminal terminal, @NonNull SaleCommunicationBehavior bank) {
        this.terminal = terminal;
        this.bank = bank;
        this.apduTrace = new MutableLiveData<>(terminal.apduTrace().text());

        ApduTrace trace = terminal.apduTrace();
        disposables.add(trace.changes()
                .throttleLatest(250, TimeUnit.MILLISECONDS, true)
                .map(version -> trace.text())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(apduTrace::setValue));
    }

    public LiveData<PosTerminal.Transaction> getTransaction() {
        return transaction;
    }

    public LiveData<Event<Boolean>> getTerminalBusy() {
        return terminalBusy;
    }

    public LiveData<Event<EmvStepEvent>> getEmvStep() {
        return emvStep;
    }

    public LiveData<String> getApduTrace() {
        return apduTrace;
    }

    public List<String> getApduTracePrintLines(int width) {
        return terminal.apduTrace().wrapped(width);
    }

    public void acceptCard(TransactionType type, long amountMinor, @Nullable String referenceNumber) {
        try {
            // The terminal has no bank of its own: this sale brings the app's (:network), which
            // also acknowledges / reverses at the host what the host approved.
            TransactionConfig config = new TransactionConfig(type, amountMinor, EntryMethod.ANY)
                    .withReferenceNumber(referenceNumber);
            PosTerminal.Transaction trx = terminal.startTransaction(config, bank, bank);
            transaction.setValue(trx);
            listenToEmvStepsOf(trx);
        } catch (TerminalBusyException busy) {
            terminalBusy.setValue(new Event<>(true));
        }
    }

    /** The EMV steps of this transaction only: the subscription ends with the transaction. */
    private void listenToEmvStepsOf(PosTerminal.Transaction trx) {
        emvStepsOfTrx.dispose();
        emvStepsOfTrx = terminal.emvSteps()
                .takeUntil(trx.steps().filter(e -> e.getStep().isEnd()))
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(event -> emvStep.setValue(new Event<>(event)));
    }

    public void cancel() {
        PosTerminal.Transaction current = transaction.getValue();
        if (current != null) {
            current.cancel();
        }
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
        cancel();
        emvStepsOfTrx.dispose();
        disposables.clear();
        super.onCleared();
    }
}
