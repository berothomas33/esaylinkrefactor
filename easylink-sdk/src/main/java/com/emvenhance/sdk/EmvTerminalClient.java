package com.emvenhance.sdk;

import android.app.Application;
import android.content.Context;
import android.os.ParcelFileDescriptor;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.param.EmvParams;
import com.emvenhance.core.terminal.PosTerminal;
import com.emvenhance.core.terminal.TerminalBusyException;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.sdk.callback.TransactionCallback;
import com.emvenhance.sdk.callback.UpdateParameterCallback;
import com.emvenhance.sdk.dto.BaseResponse;
import com.emvenhance.sdk.dto.CompleteTransRequest;
import com.emvenhance.sdk.dto.TransRequest;
import com.emvenhance.sdk.dto.TransResponse;
import com.emvenhance.sdk.dto.UpdateParameterReport;
import com.emvenhance.sdk.dto.UpdateParameterRequest;
import com.emvenhance.sdk.internal.CardSearchActivity;
import com.emvenhance.sdk.internal.HostBridge;
import com.emvenhance.sdk.internal.SdkMapper;
import com.emvenhance.sdk.model.ResultCode;
import com.emvenhance.vendor.TerminalFactory;
import com.emvenhance.vendor.VendorApplication;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import io.reactivex.rxjava3.subjects.PublishSubject;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;

/**
 * The EMV terminal for the host app (e.g. {@code momkn_card_acceptance}), in the host app's own
 * process: {@link #getInstance(Context)} returns the one client. Nothing to call first: the first
 * {@code getInstance} hands the host {@link Application} to the vendor and creates the terminal.
 *
 * <p>The SDK has full control of the card part: {@code startTransaction} opens its card search
 * screen ({@link CardSearchActivity}), and the PIN pad and application list show over it. The host
 * app keeps the bank conversation: chip pauses at {@code ONLINE_AUTHORIZATION} until
 * {@link #completeTransaction}; contactless / magstripe release at once.
 */
public final class EmvTerminalClient implements EmvTerminalClientInterface {

    private static final Object INSTANCE_LOCK = new Object();
    @Nullable
    private static EmvTerminalClient instance;

    private final Context appContext;
    private final PosTerminal terminal;

    private final Object sessionLock = new Object();
    private final CompositeDisposable paramDisposables = new CompositeDisposable();
    /** Every transaction this client starts, for {@link EmvSdkHost#transactions(Context)}. */
    private final PublishSubject<PosTerminal.Transaction> transactions = PublishSubject.create();

    @Nullable
    private ActiveSession activeSession;

    private EmvTerminalClient(@NonNull Context appContext, @NonNull PosTerminal terminal) {
        this.appContext = appContext;
        this.terminal = terminal;
    }

    /**
     * Returns the process-wide client, created on the first call: the vendor gets the host
     * {@link Application} ({@link VendorApplication#attach}) and the terminal is created
     * ({@link TerminalFactory#create}). Call it from the main thread; the first call does the
     * terminal set-up.
     */
    @NonNull
    public static EmvTerminalClientInterface getInstance(@NonNull Context context) {
        synchronized (INSTANCE_LOCK) {
            if (instance == null) {
                Application app = (Application) context.getApplicationContext();
                VendorApplication.attach(app);
                instance = new EmvTerminalClient(app, TerminalFactory.create(app));
                SdkLog.i("EmvTerminalClient created (in-process terminal)");
            }
            return instance;
        }
    }

    /** The one terminal of this process. Not EasyLink API: see {@link EmvSdkHost}. */
    @NonNull
    PosTerminal terminal() {
        return terminal;
    }

    /** The transactions this client starts from now on. See {@link EmvSdkHost}. */
    @NonNull
    Observable<PosTerminal.Transaction> transactions() {
        return transactions.hide();
    }

    @Override
    public void startTransaction(@NonNull TransRequest request,
            @NonNull TransactionCallback callback) {
        if (request == null) {
            SdkLog.w("server.startTransaction(): null request rejected");
            deliverTxFailure(callback, ResultCode.INVALID_REQUEST, "TransRequest is null");
            return;
        }
        SdkLog.i("server.startTransaction(): amount=" + request.getAmount()
                + " procCode=" + request.getProcessingCode()
                + " entryMode=0x" + Integer.toHexString(request.getEntryMode() & 0xFF)
                + " keyIndex=" + (request.getKeyIndex() & 0xFF));
        TransactionConfig config;
        try {
            config = SdkMapper.toTransactionConfig(request);
        } catch (SdkMapper.InvalidAmountException e) {
            SdkLog.w("server.startTransaction(): invalid amount — " + e.getMessage());
            deliverTxFailure(callback, ResultCode.INVALID_AMOUNT, e.getMessage());
            return;
        } catch (RuntimeException e) {
            SdkLog.w("server.startTransaction(): invalid request — " + e.getMessage());
            deliverTxFailure(callback, ResultCode.INVALID_REQUEST, e.getMessage());
            return;
        }

        HostBridge session = new HostBridge(new HostBridge.Callbacks() {
            @Override
            public void onStep(@NonNull String step, @Nullable String message) {
                callback.onStep(step, message);
            }

            @Override
            public void onStartSuccess(@NonNull TransResponse response) {
                deliverTxSuccess(callback, response);
            }

            @Override
            public void onStartFailure(@NonNull BaseResponse error) {
                deliverTxFailure(callback, error);
            }

            @Override
            public void onUiDismiss() {
                CardSearchActivity.close();
            }
        });

        // Single Tap's second tap only collects the PIN: the amount was shown on the first tap.
        String amountDisplay = config.isPinOnly() ? null : formatAmount(config.getAmountMinor());
        CardSearchActivity.begin(appContext, amountDisplay, config.getType().getLabel(),
                () -> cancelActiveSession("Cancelled by user"));

        PosTerminal.Transaction tx;
        try {
            tx = terminal.startTransaction(config, session);
        } catch (TerminalBusyException busy) {
            SdkLog.w("server.startTransaction(): terminal busy");
            CardSearchActivity.close();
            deliverTxFailure(callback, ResultCode.TERMINAL_BUSY,
                    "Terminal is busy with another transaction");
            return;
        } catch (RuntimeException e) {
            SdkLog.e("server.startTransaction(): failed to start", e);
            CardSearchActivity.close();
            deliverTxFailure(callback, ResultCode.TRANSACTION_FAILED,
                    e.getMessage() != null ? e.getMessage() : "Failed to start transaction");
            return;
        }

        ActiveSession created = new ActiveSession(tx, session);
        synchronized (sessionLock) {
            activeSession = created;
        }
        transactions.onNext(tx);

        tx.steps().subscribe(
                event -> {
                    CardSearchActivity.onStep(event);
                    session.onTransactionStep(event);
                    if (event.getStep().isEnd()) {
                        clearSession(created);
                    }
                },
                error -> {
                    SdkLog.e("server: transaction stream error", error);
                    clearSession(created);
                    CardSearchActivity.close();
                    deliverTxFailure(callback, ResultCode.TRANSACTION_FAILED,
                            error.getMessage() != null ? error.getMessage() : "Transaction error");
                });
    }

    @Override
    public void completeTransaction(@NonNull CompleteTransRequest request,
            @NonNull TransactionCallback callback) {
        if (request == null) {
            SdkLog.w("server.completeTransaction(): null request rejected");
            deliverTxFailure(callback, ResultCode.INVALID_REQUEST,
                    "CompleteTransRequest is null");
            return;
        }
        SdkLog.i("server.completeTransaction(): onlineAuthResult=" + request.getOnlineAuthResult()
                + " responseCode=" + request.getResponseCode());
        ActiveSession current;
        synchronized (sessionLock) {
            current = activeSession;
        }
        if (current == null || !current.session.isWaitingForCompletion()) {
            SdkLog.w("server.completeTransaction(): no pending chip transaction");
            deliverTxFailure(callback, ResultCode.NO_PENDING_TRANSACTION,
                    "No pending chip transaction waiting for completion");
            return;
        }

        boolean accepted = current.session.complete(request,
                new HostBridge.CompleteCallbacks() {
                    @Override
                    public void onCompleteSuccess(@NonNull TransResponse response) {
                        deliverTxSuccess(callback, response);
                    }

                    @Override
                    public void onCompleteFailure(@NonNull BaseResponse error) {
                        deliverTxFailure(callback, error);
                    }
                });
        if (!accepted) {
            SdkLog.w("server.completeTransaction(): pending chip transaction already closed");
            deliverTxFailure(callback, ResultCode.NO_PENDING_TRANSACTION,
                    "Pending chip transaction already completed or timed out");
        }
    }

    @Override
    public void updateParameterFiles(@NonNull UpdateParameterRequest request,
            @NonNull UpdateParameterCallback callback) {
        if (request == null) {
            SdkLog.w("server.updateParameterFiles(): null request rejected");
            deliverParamFailure(callback, ResultCode.INVALID_REQUEST,
                    "UpdateParameterRequest is null");
            return;
        }
        SdkLog.i("server.updateParameterFiles(): folder=" + request.getParameterFolderPath()
                + " hasZipFd=" + (request.getZipFileDescriptor() != null));
        EmvParams params = terminal.emvParams();
        if (params == null) {
            SdkLog.e("server.updateParameterFiles(): vendor has no EmvParams implementation");
            deliverParamFailure(callback, ResultCode.PARAM_UPDATE_FAILED,
                    "This terminal vendor does not support EMV parameter updates");
            return;
        }

        Single<String> job;
        ParcelFileDescriptor pfd = request.getZipFileDescriptor();
        if (pfd != null) {
            job = Single.fromCallable(() -> readAndClose(pfd))
                    .flatMap(params::applyFromZip);
        } else {
            String folderPath = request.getParameterFolderPath();
            if (folderPath == null || folderPath.trim().isEmpty()) {
                SdkLog.w("server.updateParameterFiles(): missing folderPath and zipFd");
                deliverParamFailure(callback, ResultCode.INVALID_REQUEST,
                        "Either parameterFolderPath or zipFileDescriptor must be provided");
                return;
            }
            job = params.applyFromFolder(folderPath);
        }

        paramDisposables.add(job
                .subscribeOn(Schedulers.io())
                .subscribe(
                        summary -> {
                            SdkLog.i("server.updateParameterFiles(): succeeded — " + summary);
                            deliverParamSuccess(callback, summary);
                        },
                        error -> {
                            SdkLog.e("server.updateParameterFiles(): failed", error);
                            deliverParamFailure(callback, ResultCode.PARAM_UPDATE_FAILED,
                                    error.getMessage() != null
                                            ? error.getMessage() : "Parameter update failed");
                        }));
    }

    @Override
    public void cancelTransaction() {
        SdkLog.i("server.cancelTransaction(): requested by caller");
        cancelActiveSession("Cancelled by caller");
    }

    @Override
    public boolean isTerminalBusy() {
        return terminal.isBusy();
    }

    private void cancelActiveSession(String reason) {
        ActiveSession current;
        synchronized (sessionLock) {
            current = activeSession;
        }
        if (current != null) {
            current.session.cancelPendingCompletion(reason);
            current.transaction.cancel();
        }
        CardSearchActivity.close();
    }

    private void clearSession(ActiveSession target) {
        synchronized (sessionLock) {
            if (activeSession == target) {
                activeSession = null;
            }
        }
    }

    private static byte[] readAndClose(ParcelFileDescriptor pfd) throws IOException {
        try (ParcelFileDescriptor fd = pfd;
                FileInputStream in = new FileInputStream(fd.getFileDescriptor())) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static String formatAmount(long amountMinor) {
        return String.format(Locale.US, "%.2f", amountMinor / 100.0);
    }

    private static void deliverTxSuccess(TransactionCallback cb, TransResponse response) {
        SdkLog.i("server: delivering onSuccess code=" + response.getResultCode()
                + " cardType=" + response.getCardType()
                + " pinMode=" + response.getPinEnterMode());
        cb.onSuccess(response);
    }

    private static void deliverTxFailure(TransactionCallback cb, String code,
            @Nullable String message) {
        deliverTxFailure(cb, BaseResponse.failure(code, message));
    }

    private static void deliverTxFailure(TransactionCallback cb, BaseResponse error) {
        SdkLog.w("server: delivering onFailure code=" + error.getResultCode()
                + " msg=" + error.getResultMessage());
        cb.onFailure(error);
    }

    private static void deliverParamSuccess(UpdateParameterCallback cb, String summary) {
        cb.onUpdateDone(new UpdateParameterReport(ResultCode.SUCCESS, summary));
    }

    private static void deliverParamFailure(UpdateParameterCallback cb, String code,
            @Nullable String message) {
        cb.onFailed(BaseResponse.failure(code, message));
    }

    private static final class ActiveSession {
        final PosTerminal.Transaction transaction;
        final HostBridge session;

        ActiveSession(PosTerminal.Transaction transaction, HostBridge session) {
            this.transaction = transaction;
            this.session = session;
        }
    }
}
