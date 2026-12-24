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
import com.emvenhance.core.util.EasyLog;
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
 * app keeps the bank conversation: chip and contactless pause at {@code ONLINE_AUTHORIZATION}
 * until {@link #completeTransaction} (a Single Tap twice: see
 * {@link CompleteTransRequest#ONLINE_AUTH_PIN_REQUIRED}); magstripe and manual release at once.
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
    /** When the last card data went to the host app; the gap to completeTransaction is its bank call. */
    private volatile long cardHandedAt;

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
                long start = System.currentTimeMillis();
                SdkLog.i("0.2", "EasyLink SDK " + BuildConfig.SDK_VERSION + ": first getInstance() from "
                        + SdkLog.caller() + ", setting up the terminal");
                Application app = (Application) context.getApplicationContext();
                PosTerminal created;
                try {
                    VendorApplication.attach(app);
                    SdkLog.i("0.3", "vendor attached to " + app.getClass().getName());
                    created = TerminalFactory.create(app);
                } catch (RuntimeException | Error e) {
                    SdkLog.e("0.3", "terminal set-up FAILED after "
                            + (System.currentTimeMillis() - start) + " ms: " + e, e);
                    throw e;
                }
                instance = new EmvTerminalClient(app, created);
                SdkLog.i("0.3", "terminal ready in " + (System.currentTimeMillis() - start)
                        + " ms (in-process, " + instance.terminal.getClass().getSimpleName() + ")");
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
            SdkLog.w("2.1", "startTransaction: null request rejected");
            deliverTxFailure(callback, ResultCode.INVALID_REQUEST, "TransRequest is null");
            return;
        }
        SdkLog.i("2.1", "startTransaction from " + SdkLog.caller()
                + ": amount=" + request.getAmount()
                + " procCode=" + request.getProcessingCode()
                + " entryMode=0x" + Integer.toHexString(request.getEntryMode() & 0xFF)
                + " tags=" + (request.getTagList() != null ? request.getTagList().length : 0)
                + " keyIndex=" + (request.getKeyIndex() & 0xFF)
                + " pinBlock=" + request.getPinBlockEncryptType()
                + " currency=" + request.getCurrencyLanguage() + "_" + request.getCurrencyCountry()
                + " reference=" + EasyLog.has(request.getReferenceNumber())
                + " terminalBusy=" + terminal.isBusy());
        TransactionConfig config;
        try {
            config = SdkMapper.toTransactionConfig(request);
        } catch (SdkMapper.InvalidAmountException e) {
            SdkLog.w("2.2", "startTransaction: invalid amount — " + e.getMessage());
            deliverTxFailure(callback, ResultCode.INVALID_AMOUNT, e.getMessage());
            return;
        } catch (RuntimeException e) {
            SdkLog.w("2.2", "startTransaction: invalid request — " + e.getMessage());
            deliverTxFailure(callback, ResultCode.INVALID_REQUEST, e.getMessage());
            return;
        }

        SdkLog.i("2.2", "mapped to: " + config.getType() + " amount=" + config.getAmountMinor()
                + " modesMask=0x" + Integer.toHexString(config.getAllowedModesMask())
                + " pinKeyIndex=" + config.getPinKeyIndex()
                + " aesPinBlock=" + config.isUseAesPinBlock()
                + " customTags=" + (config.getTagList() != null ? config.getTagList().length : 0));

        HostBridge session = new HostBridge(new HostBridge.Callbacks() {
            @Override
            public void onStep(@NonNull String step, @Nullable String message) {
                callback.onStep(step, message);
            }

            @Override
            public void onStartSuccess(@NonNull TransResponse response) {
                cardHandedAt = System.currentTimeMillis();
                deliverTxSuccess("5.2", callback, response);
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

        // The terminal is claimed first (core's busy check is atomic), and the card search screen
        // opens only for a transaction that started. Opening it before would reset the screen of
        // the transaction already running, and the busy refusal would then close that screen and
        // drop its Cancel: a second tap on "pay" left the running sale without a screen.
        PosTerminal.Transaction tx;
        try {
            // No HostClosing: the acceptance app sends its own confirmation / reversal after
            // startTransaction / completeTransaction, so the terminal neither acknowledges nor
            // reverses, and shows no closing step that reaches no host.
            tx = terminal.startTransaction(config, session);
        } catch (TerminalBusyException busy) {
            SdkLog.w("2.4", "startTransaction: terminal busy, refused (the running transaction"
                    + " and its screen are left as they are)");
            deliverTxFailure(callback, ResultCode.TERMINAL_BUSY,
                    "Terminal is busy with another transaction");
            return;
        } catch (RuntimeException e) {
            SdkLog.e("2.4", "startTransaction: failed to start", e);
            deliverTxFailure(callback, ResultCode.TRANSACTION_FAILED,
                    e.getMessage() != null ? e.getMessage() : "Failed to start transaction");
            return;
        }

        // Registered before the screen opens, so its Cancel always finds this transaction.
        ActiveSession created = new ActiveSession(tx, session);
        synchronized (sessionLock) {
            activeSession = created;
        }

        // Steps the transaction published before this reach the screen through the replay below.
        CardSearchActivity.begin(appContext, formatAmount(config.getAmountMinor()),
                config.getType().getLabel(),
                () -> cancelActiveSession("Cancelled by user"));

        transactions.onNext(tx);
        SdkLog.i("2.4", "startTransaction: running as " + tx.tag());

        tx.steps().subscribe(
                event -> {
                    CardSearchActivity.onStep(event);
                    session.onTransactionStep(event);
                    if (event.getStep().isEnd()) {
                        clearSession(created);
                    }
                },
                error -> {
                    SdkLog.e("9.0", tx.tag() + " transaction stream error", error);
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
            SdkLog.w("7.1", "completeTransaction: null request rejected");
            deliverTxFailure(callback, ResultCode.INVALID_REQUEST,
                    "CompleteTransRequest is null");
            return;
        }
        long handed = cardHandedAt;
        SdkLog.i("7.1", "completeTransaction from " + SdkLog.caller()
                + (handed > 0 ? " (" + (System.currentTimeMillis() - handed)
                        + " ms after the card data was handed over: the host app's bank call)" : "")
                + ": onlineAuthResult=" + request.getOnlineAuthResult()
                + " (2=failed, 1=denied, 3=PIN required; otherwise the responseCode decides)"
                + " responseCode=" + request.getResponseCode()
                + " authCode=" + EasyLog.has(request.getAuthCode())
                + " issuerAuthData(ARPC)=" + EasyLog.len(request.getIssuerAuthData())
                + " script71=" + EasyLog.len(request.getIssuerScript71())
                + " script72=" + EasyLog.len(request.getIssuerScript72())
                + " field55=" + EasyLog.len(request.getField55()));
        ActiveSession current;
        synchronized (sessionLock) {
            current = activeSession;
        }
        if (current == null || !current.session.isWaitingForCompletion()) {
            SdkLog.w("7.1", "completeTransaction: no transaction is waiting for it");
            deliverTxFailure(callback, ResultCode.NO_PENDING_TRANSACTION,
                    "No pending transaction waiting for completion");
            return;
        }

        boolean accepted = current.session.complete(request,
                new HostBridge.CompleteCallbacks() {
                    @Override
                    public void onCompleteSuccess(@NonNull TransResponse response) {
                        deliverTxSuccess("9.3", callback, response);
                    }

                    @Override
                    public void onCompleteFailure(@NonNull BaseResponse error) {
                        deliverTxFailure(callback, error);
                    }
                });
        if (!accepted) {
            SdkLog.w("7.1", "completeTransaction: the transaction already completed or timed out");
            deliverTxFailure(callback, ResultCode.NO_PENDING_TRANSACTION,
                    "Pending transaction already completed or timed out");
        }
    }

    @Override
    public void updateParameterFiles(@NonNull UpdateParameterRequest request,
            @NonNull UpdateParameterCallback callback) {
        if (request == null) {
            SdkLog.w("P", "updateParameterFiles: null request rejected");
            deliverParamFailure(callback, ResultCode.INVALID_REQUEST,
                    "UpdateParameterRequest is null");
            return;
        }
        SdkLog.i("P", "updateParameterFiles from " + SdkLog.caller()
                + ": folder=" + request.getParameterFolderPath()
                + " hasZipFd=" + (request.getZipFileDescriptor() != null));
        long paramStart = System.currentTimeMillis();
        EmvParams params = terminal.emvParams();
        if (params == null) {
            SdkLog.e("P", "updateParameterFiles: this vendor has no EmvParams", null);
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
                SdkLog.w("P", "updateParameterFiles: neither folderPath nor zipFd");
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
                            SdkLog.i("P", "updateParameterFiles: done in "
                                    + (System.currentTimeMillis() - paramStart) + " ms — " + summary);
                            deliverParamSuccess(callback, summary);
                        },
                        error -> {
                            SdkLog.e("P", "updateParameterFiles: failed after "
                                    + (System.currentTimeMillis() - paramStart) + " ms", error);
                            deliverParamFailure(callback, ResultCode.PARAM_UPDATE_FAILED,
                                    error.getMessage() != null
                                            ? error.getMessage() : "Parameter update failed");
                        }));
    }

    @Override
    public void cancelTransaction() {
        SdkLog.i("C", "cancelTransaction from " + SdkLog.caller()
                + " (terminal busy=" + terminal.isBusy() + ")");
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

    private static void deliverTxSuccess(String step, TransactionCallback cb,
            TransResponse response) {
        SdkLog.i(step, "-> host app onSuccess: code=" + response.getResultCode()
                + " msg=" + response.getResultMessage()
                + " cardType=" + response.getCardType()
                + " cvm=" + response.getPinEnterMode()
                + " emvResult=" + response.getEmvResult());
        cb.onSuccess(response);
    }

    private static void deliverTxFailure(TransactionCallback cb, String code,
            @Nullable String message) {
        deliverTxFailure(cb, BaseResponse.failure(code, message));
    }

    private static void deliverTxFailure(TransactionCallback cb, BaseResponse error) {
        SdkLog.w("9.3", "-> host app onFailure: code=" + error.getResultCode()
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
