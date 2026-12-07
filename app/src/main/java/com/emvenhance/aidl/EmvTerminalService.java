package com.emvenhance.aidl;

import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.EmvEnhanceApp;
import com.emvenhance.core.param.EmvParams;
import com.emvenhance.core.terminal.PosTerminal;
import com.emvenhance.core.terminal.TerminalBusyException;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.sdk.EmvSdkConstants;
import com.emvenhance.sdk.SdkLog;
import com.emvenhance.sdk.aidl.IEmvTerminalService;
import com.emvenhance.sdk.aidl.ITransactionCallback;
import com.emvenhance.sdk.aidl.IUpdateParameterCallback;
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
 * Exported bound AIDL service exposing this terminal's EMV runner and parameter updater to
 * external POS apps (specifically {@code momkn_card_acceptance} as a drop-in EasyLink replacement).
 */
public final class EmvTerminalService extends Service {

    private final Object sessionLock = new Object();
    private final CompositeDisposable paramDisposables = new CompositeDisposable();

    @Nullable
    private ActiveSession activeSession;

    private final IEmvTerminalService.Stub binder = new IEmvTerminalService.Stub() {

        @Override
        public void startTransaction(TransRequest request, ITransactionCallback callback) {
            if (callback == null) {
                SdkLog.w("server.startTransaction(): null callback ignored");
                return;
            }
            if (!isCallerAuthorized()) {
                SdkLog.w("server.startTransaction(): unauthorized caller rejected");
                deliverTxFailure(callback, ResultCode.UNAUTHORIZED_CALLER,
                        "Caller lacks permission " + EmvSdkConstants.PERMISSION_USE_SERVICE);
                return;
            }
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

            PosTerminal terminal = terminal();
            ExternalHostSession session = new ExternalHostSession(new ExternalHostSession.Callbacks() {
                @Override
                public void onStep(@NonNull String step, @Nullable String message) {
                    if (message != null && !message.isEmpty()) {
                        AidlUiHost.updateMessage(message);
                    }
                    deliverTxStep(callback, step, message);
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
            AidlTransactionActivity.launch(EmvTerminalService.this, title, amountDisplay,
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

            ActiveSession created = new ActiveSession(tx, session, callback.asBinder());
            synchronized (sessionLock) {
                activeSession = created;
            }
            created.linkDeath(() -> {
                SdkLog.w("server: client process died during transaction — cancelling");
                cancelActiveSession("Client process disconnected");
            });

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
        public void completeTransaction(CompleteTransRequest request,
                ITransactionCallback callback) {
            if (callback == null) {
                return;
            }
            if (!isCallerAuthorized()) {
                SdkLog.w("server.completeTransaction(): unauthorized caller rejected");
                deliverTxFailure(callback, ResultCode.UNAUTHORIZED_CALLER,
                        "Caller lacks permission " + EmvSdkConstants.PERMISSION_USE_SERVICE);
                return;
            }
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
        public void updateParameterFiles(UpdateParameterRequest request,
                IUpdateParameterCallback callback) {
            if (callback == null) {
                return;
            }
            if (!isCallerAuthorized()) {
                SdkLog.w("server.updateParameterFiles(): unauthorized caller rejected");
                deliverParamFailure(callback, ResultCode.UNAUTHORIZED_CALLER,
                        "Caller lacks permission " + EmvSdkConstants.PERMISSION_USE_SERVICE);
                return;
            }
            if (request == null) {
                SdkLog.w("server.updateParameterFiles(): null request rejected");
                deliverParamFailure(callback, ResultCode.INVALID_REQUEST,
                        "UpdateParameterRequest is null");
                return;
            }
            SdkLog.i("server.updateParameterFiles(): folder=" + request.getParameterFolderPath()
                    + " hasZipFd=" + (request.getZipFileDescriptor() != null));
            EmvParams params = terminal().emvParams();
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
            if (!isCallerAuthorized()) {
                return;
            }
            SdkLog.i("server.cancelTransaction(): requested by caller");
            cancelActiveSession("Cancelled by caller");
        }

        @Override
        public boolean isTerminalBusy() {
            if (!isCallerAuthorized()) {
                return false;
            }
            return terminal().isBusy();
        }
    };

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        SdkLog.i("server.onBind(): action=" + (intent != null ? intent.getAction() : "null"));
        return binder;
    }

    @Override
    public void onDestroy() {
        SdkLog.i("server.onDestroy()");
        cancelActiveSession("Terminal service destroyed");
        paramDisposables.clear();
        super.onDestroy();
    }

    private PosTerminal terminal() {
        return ((EmvEnhanceApp) getApplication()).getTerminal();
    }

    private boolean isCallerAuthorized() {
        return checkCallingPermission(EmvSdkConstants.PERMISSION_USE_SERVICE)
                == PackageManager.PERMISSION_GRANTED;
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
        target.unlinkDeath();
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

    private static void deliverTxStep(ITransactionCallback cb, String step,
            @Nullable String message) {
        try {
            cb.onStep(step, message);
        } catch (RemoteException e) {
            SdkLog.w("server: failed to deliver onStep: " + e.getMessage());
        }
    }

    private static void deliverTxSuccess(ITransactionCallback cb, TransResponse response) {
        try {
            SdkLog.i("server: delivering onSuccess code=" + response.getResultCode()
                    + " cardType=" + response.getCardType()
                    + " pinMode=" + response.getPinEnterMode());
            cb.onSuccess(response);
        } catch (RemoteException e) {
            SdkLog.w("server: failed to deliver onSuccess: " + e.getMessage());
        }
    }

    private static void deliverTxFailure(ITransactionCallback cb, String code,
            @Nullable String message) {
        deliverTxFailure(cb, BaseResponse.failure(code, message));
    }

    private static void deliverTxFailure(ITransactionCallback cb, BaseResponse error) {
        try {
            SdkLog.w("server: delivering onFailure code=" + error.getResultCode()
                    + " msg=" + error.getResultMessage());
            cb.onFailure(error);
        } catch (RemoteException e) {
            SdkLog.w("server: failed to deliver onFailure: " + e.getMessage());
        }
    }

    private static void deliverParamSuccess(IUpdateParameterCallback cb, String summary) {
        try {
            cb.onUpdateDone(new UpdateParameterReport(ResultCode.SUCCESS, summary));
        } catch (RemoteException e) {
            SdkLog.w("server: failed to deliver onUpdateDone: " + e.getMessage());
        }
    }

    private static void deliverParamFailure(IUpdateParameterCallback cb, String code,
            @Nullable String message) {
        try {
            cb.onFailed(BaseResponse.failure(code, message));
        } catch (RemoteException e) {
            SdkLog.w("server: failed to deliver param onFailed: " + e.getMessage());
        }
    }

    private static final class ActiveSession {
        final PosTerminal.Transaction transaction;
        final ExternalHostSession session;
        @Nullable
        final IBinder clientBinder;
        @Nullable
        private IBinder.DeathRecipient deathRecipient;

        ActiveSession(PosTerminal.Transaction transaction, ExternalHostSession session,
                @Nullable IBinder clientBinder) {
            this.transaction = transaction;
            this.session = session;
            this.clientBinder = clientBinder;
        }

        void linkDeath(Runnable onDied) {
            if (clientBinder == null) {
                return;
            }
            IBinder.DeathRecipient recipient = onDied::run;
            try {
                clientBinder.linkToDeath(recipient, 0);
                this.deathRecipient = recipient;
            } catch (RemoteException e) {
                onDied.run();
            }
        }

        void unlinkDeath() {
            if (clientBinder != null && deathRecipient != null) {
                try {
                    clientBinder.unlinkToDeath(deathRecipient, 0);
                } catch (RuntimeException ignored) {
                }
                deathRecipient = null;
            }
        }
    }
}
