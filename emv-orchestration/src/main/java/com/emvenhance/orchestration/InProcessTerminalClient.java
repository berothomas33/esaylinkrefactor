package com.emvenhance.orchestration;

import android.content.Context;
import android.os.ParcelFileDescriptor;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.param.EmvParams;
import com.emvenhance.core.terminal.PosTerminal;
import com.emvenhance.core.terminal.TerminalBusyException;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.sdk.EmvTerminalClientInterface;
import com.emvenhance.sdk.SdkLog;
import com.emvenhance.sdk.callback.ConnectionListener;
import com.emvenhance.sdk.callback.TransactionCallback;
import com.emvenhance.sdk.callback.UpdateParameterCallback;
import com.emvenhance.sdk.dto.BaseResponse;
import com.emvenhance.sdk.dto.CompleteTransRequest;
import com.emvenhance.sdk.dto.TransRequest;
import com.emvenhance.sdk.dto.TransResponse;
import com.emvenhance.sdk.dto.UpdateParameterReport;
import com.emvenhance.sdk.dto.UpdateParameterRequest;
import com.emvenhance.sdk.model.ResultCode;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;

/**
 * In-process implementation of {@link EmvTerminalClientInterface}.
 *
 * <p>This is the port of the old {@code EmvTerminalService} AIDL stub: instead of receiving
 * parcelable calls over Binder, the integrating app calls this class directly through
 * {@link com.emvenhance.sdk.EmvTerminalClient#getInstance(Context)}. The transaction lifecycle is
 * unchanged — chip pauses at {@code ONLINE_AUTHORIZATION} until {@link #completeTransaction}, while
 * contactless / magstripe release immediately.
 */
public final class InProcessTerminalClient implements EmvTerminalClientInterface {

    private final Context appContext;
    private final PosTerminal terminal;

    private final Object sessionLock = new Object();
    private final CompositeDisposable paramDisposables = new CompositeDisposable();

    @Nullable
    private ActiveSession activeSession;

    InProcessTerminalClient(@NonNull Context appContext, @NonNull PosTerminal terminal) {
        this.appContext = appContext;
        this.terminal = terminal;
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
            config = AidlMapper.toTransactionConfig(request);
        } catch (AidlMapper.InvalidAmountException e) {
            SdkLog.w("server.startTransaction(): invalid amount — " + e.getMessage());
            deliverTxFailure(callback, ResultCode.INVALID_AMOUNT, e.getMessage());
            return;
        } catch (RuntimeException e) {
            SdkLog.w("server.startTransaction(): invalid request — " + e.getMessage());
            deliverTxFailure(callback, ResultCode.INVALID_REQUEST, e.getMessage());
            return;
        }

        ExternalHostSession session = new ExternalHostSession(new ExternalHostSession.Callbacks() {
            @Override
            public void onStep(@NonNull String step, @Nullable String message) {
                if (message != null && !message.isEmpty()) {
                    AidlUiHost.updateMessage(message);
                }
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
                AidlUiHost.finishSession();
            }
        });

        String title = config.getType().getLabel();
        String amountDisplay = config.getType() == TransactionType.SINGLE_TAP_PIN
                ? null : formatAmount(config.getAmountMinor());
        AidlUiHost.beginSession(title, "Starting transaction...",
                () -> cancelActiveSession("Cancelled by user"));
        AidlTransactionActivity.launch(appContext, title, amountDisplay,
                "Starting transaction...");

        PosTerminal.Transaction tx;
        try {
            tx = terminal.startTransaction(config, session);
        } catch (TerminalBusyException busy) {
            SdkLog.w("server.startTransaction(): terminal busy");
            AidlUiHost.finishSession();
            deliverTxFailure(callback, ResultCode.TERMINAL_BUSY,
                    "Terminal is busy with another transaction");
            return;
        } catch (RuntimeException e) {
            SdkLog.e("server.startTransaction(): failed to start", e);
            AidlUiHost.finishSession();
            deliverTxFailure(callback, ResultCode.TRANSACTION_FAILED,
                    e.getMessage() != null ? e.getMessage() : "Failed to start transaction");
            return;
        }

        ActiveSession created = new ActiveSession(tx, session);
        synchronized (sessionLock) {
            activeSession = created;
        }

        tx.steps().subscribe(
                event -> {
                    session.onTransactionStep(event);
                    if (event.getStep().isEnd()) {
                        clearSession(created);
                    }
                },
                error -> {
                    SdkLog.e("server: transaction stream error", error);
                    clearSession(created);
                    AidlUiHost.finishSession();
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
                new ExternalHostSession.CompleteCallbacks() {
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

    @Override
    public boolean isConnected() {
        return true;
    }

    @Override
    public void connect(@Nullable ConnectionListener listener) {
        SdkLog.d("client.connect(): in-process terminal is always connected");
        if (listener != null) {
            listener.onConnected();
        }
    }

    @Override
    public void disconnect() {
        SdkLog.d("client.disconnect(): cancelling any active in-process transaction");
        cancelActiveSession("Disconnected from terminal");
        paramDisposables.clear();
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
        AidlUiHost.finishSession();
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
        final ExternalHostSession session;

        ActiveSession(PosTerminal.Transaction transaction, ExternalHostSession session) {
            this.transaction = transaction;
            this.session = session;
        }
    }
}
