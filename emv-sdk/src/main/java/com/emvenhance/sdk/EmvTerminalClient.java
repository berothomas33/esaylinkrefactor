package com.emvenhance.sdk;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.IBinder;
import android.os.RemoteException;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.sdk.aidl.IEmvTerminalService;
import com.emvenhance.sdk.aidl.ITransactionCallback;
import com.emvenhance.sdk.aidl.IUpdateParameterCallback;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Thread-safe AIDL client manager for connecting external apps to the EMV terminal server APK.
 *
 * <p>Supports lazy auto-binding on the first call (matching {@code EasyLinkManager.getInstance}),
 * explicit {@link #connect(ConnectionListener)} / {@link #disconnect()}, fail-closed connection
 * timeouts, and automatic in-flight error reporting if the remote server process dies.
 */
public final class EmvTerminalClient implements EmvTerminalClientInterface {

    /**
     * Long enough for a cold start of the server app: on PAX A920Pro/A8900 a first bind after
     * install or process death took 7-8 s (handleBindApplication + MultiDex), so 5 s failed.
     */
    static final long DEFAULT_BIND_TIMEOUT_MS = 15_000L;

    private static final Object SINGLETON_LOCK = new Object();
    @Nullable
    private static EmvTerminalClient instance;
    @Nullable
    private static InProcessFactory inProcessFactory;
    @Nullable
    private static EmvTerminalClientInterface inProcessInstance;

    /**
     * Creates the process-local terminal used instead of binding to the AIDL server APK.
     *
     * <p>Installed by the orchestrator AAR at startup via
     * {@link #installInProcessFactory(InProcessFactory)}.
     */
    public interface InProcessFactory {

        @NonNull
        EmvTerminalClientInterface create(@NonNull Context context);
    }

    private final ServiceConnector connector;
    private final long bindTimeoutMs;
    private final ScheduledExecutorService timeoutScheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "EmvSdkClientTimeout");
                t.setDaemon(true);
                return t;
            });

    private final Object lock = new Object();
    private final List<PendingOperation> pendingQueue = new ArrayList<>();
    private final Set<InFlightFailureHandler> activeCalls = ConcurrentHashMap.newKeySet();

    @Nullable
    private IEmvTerminalService service;
    @Nullable
    private IBinder linkedBinder;
    @Nullable
    private ConnectionListener connectionListener;
    @Nullable
    private ScheduledFuture<?> bindTimeoutTask;
    private boolean binding;

    private final IBinder.DeathRecipient deathRecipient = () ->
            handleDisconnected("Terminal service process died");

    /**
     * Returns the process-wide client instance, auto-discovering the installed server APK via
     * {@link EmvSdkConstants#SERVICE_ACTION}, unless an in-process factory has been installed.
     */
    @NonNull
    public static EmvTerminalClientInterface getInstance(@NonNull Context context) {
        return getInstance(context, null);
    }

    /**
     * Returns the process-wide client instance, optionally pinned to a specific server package.
     */
    @NonNull
    public static EmvTerminalClientInterface getInstance(@NonNull Context context,
            @Nullable String serverPackage) {
        synchronized (SINGLETON_LOCK) {
            if (serverPackage == null && inProcessFactory != null) {
                if (inProcessInstance == null) {
                    inProcessInstance = inProcessFactory.create(context.getApplicationContext());
                }
                return inProcessInstance;
            }
            if (instance == null) {
                instance = new EmvTerminalClient(
                        new AndroidServiceConnector(context.getApplicationContext(), serverPackage),
                        DEFAULT_BIND_TIMEOUT_MS);
            }
            return instance;
        }
    }

    /**
     * Installs a process-local factory. After this call {@link #getInstance(Context)} returns the
     * in-process implementation instead of binding to the AIDL server APK.
     */
    public static void installInProcessFactory(@NonNull InProcessFactory factory) {
        synchronized (SINGLETON_LOCK) {
            inProcessFactory = factory;
            inProcessInstance = null;
            instance = null;
        }
    }

    /** Creates an independent client instance pinned to a specific server package (or auto-discovered). */
    @NonNull
    public static EmvTerminalClient create(@NonNull Context context,
            @Nullable String serverPackage) {
        return new EmvTerminalClient(
                new AndroidServiceConnector(context.getApplicationContext(), serverPackage),
                DEFAULT_BIND_TIMEOUT_MS);
    }

    EmvTerminalClient(@NonNull ServiceConnector connector, long bindTimeoutMs) {
        this.connector = connector;
        this.bindTimeoutMs = bindTimeoutMs;
    }

    @Override
    public void connect(@Nullable ConnectionListener listener) {
        SdkLog.i("client.connect() requested");
        boolean alreadyConnected;
        synchronized (lock) {
            this.connectionListener = listener;
            alreadyConnected = isAliveLocked();
            if (!alreadyConnected && !binding) {
                startBindLocked();
            }
        }
        if (alreadyConnected) {
            SdkLog.d("client.connect(): already connected");
            if (listener != null) {
                listener.onConnected();
            }
        }
    }

    @Override
    public void disconnect() {
        SdkLog.i("client.disconnect()");
        ConnectionListener listener;
        List<PendingOperation> queued;
        synchronized (lock) {
            cancelBindTimeoutLocked();
            unlinkDeathRecipientLocked();
            service = null;
            binding = false;
            listener = connectionListener;
            queued = new ArrayList<>(pendingQueue);
            pendingQueue.clear();
        }
        connector.unbind();
        failQueued(queued, ResultCode.SERVICE_NOT_CONNECTED, "Disconnected from terminal service");
        failActiveCalls(ResultCode.SERVICE_NOT_CONNECTED, "Disconnected from terminal service");
        if (listener != null) {
            listener.onDisconnected();
        }
    }

    @Override
    public boolean isConnected() {
        synchronized (lock) {
            return isAliveLocked();
        }
    }

    @Override
    public void startTransaction(@NonNull TransRequest request,
            @NonNull TransactionCallback callback) {
        if (request == null) {
            SdkLog.w("client.startTransaction(): rejected null request");
            callback.onFailure(BaseResponse.failure(
                    ResultCode.INVALID_REQUEST, "TransRequest must not be null"));
            return;
        }
        SdkLog.i("client.startTransaction(): amount=" + request.getAmount()
                + " procCode=" + request.getProcessingCode()
                + " entryMode=0x" + Integer.toHexString(request.getEntryMode() & 0xFF)
                + " keyIndex=" + (request.getKeyIndex() & 0xFF)
                + " pinEncrypt=" + request.getPinBlockEncryptType());
        executeOrQueue(new PendingOperation() {
            @Override
            public void run(IEmvTerminalService svc) {
                OneShotTransactionCallback ipcCallback = new OneShotTransactionCallback(callback);
                activeCalls.add(ipcCallback);
                try {
                    SdkLog.d("client.startTransaction(): dispatching over AIDL");
                    svc.startTransaction(request, ipcCallback);
                } catch (RemoteException | RuntimeException e) {
                    SdkLog.e("client.startTransaction(): IPC failed", e);
                    ipcCallback.failLocally(ResultCode.REMOTE_ERROR,
                            "startTransaction failed: " + messageOf(e));
                }
            }

            @Override
            public void fail(String code, String message) {
                SdkLog.w("client.startTransaction(): failed before IPC code=" + code + " msg=" + message);
                callback.onFailure(BaseResponse.failure(code, message));
            }
        });
    }

    @Override
    public void completeTransaction(@NonNull CompleteTransRequest request,
            @NonNull TransactionCallback callback) {
        if (request == null) {
            SdkLog.w("client.completeTransaction(): rejected null request");
            callback.onFailure(BaseResponse.failure(
                    ResultCode.INVALID_REQUEST, "CompleteTransRequest must not be null"));
            return;
        }
        SdkLog.i("client.completeTransaction(): onlineAuthResult=" + request.getOnlineAuthResult()
                + " responseCode=" + request.getResponseCode()
                + " has91=" + (request.getIssuerAuthData() != null && !request.getIssuerAuthData().isEmpty())
                + " has71=" + (request.getIssuerScript71() != null && !request.getIssuerScript71().isEmpty())
                + " has72=" + (request.getIssuerScript72() != null && !request.getIssuerScript72().isEmpty()));
        executeOrQueue(new PendingOperation() {
            @Override
            public void run(IEmvTerminalService svc) {
                OneShotTransactionCallback ipcCallback = new OneShotTransactionCallback(callback);
                activeCalls.add(ipcCallback);
                try {
                    SdkLog.d("client.completeTransaction(): dispatching over AIDL");
                    svc.completeTransaction(request, ipcCallback);
                } catch (RemoteException | RuntimeException e) {
                    SdkLog.e("client.completeTransaction(): IPC failed", e);
                    ipcCallback.failLocally(ResultCode.REMOTE_ERROR,
                            "completeTransaction failed: " + messageOf(e));
                }
            }

            @Override
            public void fail(String code, String message) {
                SdkLog.w("client.completeTransaction(): failed before IPC code=" + code + " msg=" + message);
                callback.onFailure(BaseResponse.failure(code, message));
            }
        });
    }

    @Override
    public void updateParameterFiles(@NonNull UpdateParameterRequest request,
            @NonNull UpdateParameterCallback callback) {
        if (request == null) {
            SdkLog.w("client.updateParameterFiles(): rejected null request");
            callback.onFailed(BaseResponse.failure(
                    ResultCode.INVALID_REQUEST, "UpdateParameterRequest must not be null"));
            return;
        }
        SdkLog.i("client.updateParameterFiles(): folder=" + request.getParameterFolderPath()
                + " hasZipFd=" + (request.getZipFileDescriptor() != null));
        executeOrQueue(new PendingOperation() {
            @Override
            public void run(IEmvTerminalService svc) {
                OneShotParamCallback ipcCallback = new OneShotParamCallback(callback);
                activeCalls.add(ipcCallback);
                try {
                    SdkLog.d("client.updateParameterFiles(): dispatching over AIDL");
                    svc.updateParameterFiles(request, ipcCallback);
                } catch (RemoteException | RuntimeException e) {
                    SdkLog.e("client.updateParameterFiles(): IPC failed", e);
                    ipcCallback.failLocally(ResultCode.REMOTE_ERROR,
                            "updateParameterFiles failed: " + messageOf(e));
                }
            }

            @Override
            public void fail(String code, String message) {
                SdkLog.w("client.updateParameterFiles(): failed before IPC code=" + code + " msg=" + message);
                callback.onFailed(BaseResponse.failure(code, message));
            }
        });
    }

    @Override
    public void cancelTransaction() {
        IEmvTerminalService svc;
        synchronized (lock) {
            svc = isAliveLocked() ? service : null;
        }
        if (svc == null) {
            SdkLog.d("client.cancelTransaction(): ignored, service not connected");
            return;
        }
        SdkLog.i("client.cancelTransaction(): sending cancel over AIDL");
        try {
            svc.cancelTransaction();
        } catch (RemoteException | RuntimeException e) {
            SdkLog.w("client.cancelTransaction(): IPC failed: " + messageOf(e));
        }
    }

    @Override
    public boolean isTerminalBusy() {
        IEmvTerminalService svc;
        synchronized (lock) {
            svc = isAliveLocked() ? service : null;
        }
        if (svc == null) {
            return false;
        }
        try {
            return svc.isTerminalBusy();
        } catch (RemoteException | RuntimeException e) {
            return false;
        }
    }

    private void executeOrQueue(PendingOperation op) {
        IEmvTerminalService ready = null;
        String immediateFailure = null;
        synchronized (lock) {
            if (isAliveLocked()) {
                ready = service;
            } else {
                pendingQueue.add(op);
                if (!binding) {
                    immediateFailure = startBindLocked();
                }
            }
        }
        if (ready != null) {
            op.run(ready);
        } else if (immediateFailure != null) {
            List<PendingOperation> queued;
            synchronized (lock) {
                queued = new ArrayList<>(pendingQueue);
                pendingQueue.clear();
            }
            failQueued(queued, ResultCode.SERVICE_NOT_CONNECTED, immediateFailure);
        }
    }

    /** Starts binding while holding {@link #lock}. Returns an error message if bind cannot start. */
    @Nullable
    private String startBindLocked() {
        binding = true;
        String bindError = connector.bind(new ServiceConnector.Callbacks() {
            @Override
            public void onConnected(IEmvTerminalService boundService) {
                handleConnected(boundService);
            }

            @Override
            public void onDisconnected(String reason) {
                handleDisconnected(reason);
            }
        });
        if (bindError != null) {
            binding = false;
            return bindError;
        }
        cancelBindTimeoutLocked();
        bindTimeoutTask = timeoutScheduler.schedule(this::onBindTimeout,
                bindTimeoutMs, TimeUnit.MILLISECONDS);
        return null;
    }

    private void handleConnected(IEmvTerminalService boundService) {
        List<PendingOperation> queued;
        ConnectionListener listener;
        synchronized (lock) {
            cancelBindTimeoutLocked();
            unlinkDeathRecipientLocked();
            service = boundService;
            binding = false;
            linkDeathRecipientLocked(boundService);
            queued = new ArrayList<>(pendingQueue);
            pendingQueue.clear();
            listener = connectionListener;
        }
        SdkLog.i("client: connected to EMV terminal service (flushing " + queued.size() + " queued call(s))");
        if (listener != null) {
            listener.onConnected();
        }
        for (PendingOperation op : queued) {
            op.run(boundService);
        }
    }

    private void handleDisconnected(String reason) {
        SdkLog.w("client: disconnected from EMV terminal service — " + reason);
        ConnectionListener listener;
        List<PendingOperation> queued;
        synchronized (lock) {
            cancelBindTimeoutLocked();
            unlinkDeathRecipientLocked();
            service = null;
            binding = false;
            listener = connectionListener;
            queued = new ArrayList<>(pendingQueue);
            pendingQueue.clear();
        }
        failQueued(queued, ResultCode.SERVICE_NOT_CONNECTED, reason);
        failActiveCalls(ResultCode.REMOTE_ERROR, reason);
        if (listener != null) {
            listener.onDisconnected();
        }
    }

    private void onBindTimeout() {
        SdkLog.w("client: bind timed out after " + bindTimeoutMs + " ms");
        List<PendingOperation> queued;
        synchronized (lock) {
            if (isAliveLocked() || !binding) {
                return;
            }
            binding = false;
            bindTimeoutTask = null;
            queued = new ArrayList<>(pendingQueue);
            pendingQueue.clear();
        }
        connector.unbind();
        failQueued(queued, ResultCode.SERVICE_NOT_CONNECTED,
                "Timed out connecting to EMV terminal service");
    }

    private boolean isAliveLocked() {
        if (service == null) {
            return false;
        }
        IBinder binder = service.asBinder();
        return binder == null || binder.isBinderAlive();
    }

    private void linkDeathRecipientLocked(IEmvTerminalService boundService) {
        IBinder binder = boundService.asBinder();
        if (binder == null) {
            return;
        }
        try {
            binder.linkToDeath(deathRecipient, 0);
            linkedBinder = binder;
        } catch (RemoteException ignored) {
            linkedBinder = null;
        }
    }

    private void unlinkDeathRecipientLocked() {
        if (linkedBinder != null) {
            try {
                linkedBinder.unlinkToDeath(deathRecipient, 0);
            } catch (RuntimeException ignored) {
            }
            linkedBinder = null;
        }
    }

    private void cancelBindTimeoutLocked() {
        if (bindTimeoutTask != null) {
            bindTimeoutTask.cancel(false);
            bindTimeoutTask = null;
        }
    }

    private void failQueued(List<PendingOperation> queued, String code, String message) {
        for (PendingOperation op : queued) {
            op.fail(code, message);
        }
    }

    private void failActiveCalls(String code, String message) {
        List<InFlightFailureHandler> snapshot = new ArrayList<>(activeCalls);
        for (InFlightFailureHandler handler : snapshot) {
            handler.failLocally(code, message);
        }
    }

    private static String messageOf(Throwable t) {
        return t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
    }

    private interface PendingOperation {
        void run(IEmvTerminalService service);

        void fail(String code, String message);
    }

    private interface InFlightFailureHandler {
        void failLocally(String code, String message);
    }

    private final class OneShotTransactionCallback extends ITransactionCallback.Stub
            implements InFlightFailureHandler {

        private final TransactionCallback delegate;
        private final AtomicBoolean finished = new AtomicBoolean(false);

        OneShotTransactionCallback(TransactionCallback delegate) {
            this.delegate = delegate;
        }

        @Override
        public void onStep(String step, String message) {
            if (!finished.get()) {
                SdkLog.d("client callback onStep: " + step + (message != null ? " — " + message : ""));
                delegate.onStep(step != null ? step : "", message);
            }
        }

        @Override
        public void onSuccess(TransResponse response) {
            if (finished.compareAndSet(false, true)) {
                activeCalls.remove(this);
                TransResponse safe = response != null ? response : new TransResponse();
                SdkLog.i("client callback onSuccess: code=" + safe.getResultCode()
                        + " cardType=" + safe.getCardType()
                        + " pinMode=" + safe.getPinEnterMode()
                        + " emvResult=" + safe.getEmvResult());
                delegate.onSuccess(safe);
            }
        }

        @Override
        public void onFailure(BaseResponse error) {
            if (finished.compareAndSet(false, true)) {
                activeCalls.remove(this);
                BaseResponse safe = error != null ? error
                        : BaseResponse.failure(ResultCode.TRANSACTION_FAILED, "Transaction failed");
                SdkLog.w("client callback onFailure: code=" + safe.getResultCode()
                        + " msg=" + safe.getResultMessage());
                delegate.onFailure(safe);
            }
        }

        @Override
        public void failLocally(String code, String message) {
            if (finished.compareAndSet(false, true)) {
                activeCalls.remove(this);
                SdkLog.w("client callback local failure: code=" + code + " msg=" + message);
                delegate.onFailure(BaseResponse.failure(code, message));
            }
        }
    }

    private final class OneShotParamCallback extends IUpdateParameterCallback.Stub
            implements InFlightFailureHandler {

        private final UpdateParameterCallback delegate;
        private final AtomicBoolean finished = new AtomicBoolean(false);

        OneShotParamCallback(UpdateParameterCallback delegate) {
            this.delegate = delegate;
        }

        @Override
        public void onUpdateDone(UpdateParameterReport report) {
            if (finished.compareAndSet(false, true)) {
                activeCalls.remove(this);
                UpdateParameterReport safe = report != null ? report
                        : new UpdateParameterReport(ResultCode.SUCCESS, "Success");
                SdkLog.i("client param callback onUpdateDone: code=" + safe.getResultCode()
                        + " msg=" + safe.getResultMessage());
                delegate.onUpdateDone(safe);
            }
        }

        @Override
        public void onFailed(BaseResponse error) {
            if (finished.compareAndSet(false, true)) {
                activeCalls.remove(this);
                BaseResponse safe = error != null ? error
                        : BaseResponse.failure(ResultCode.PARAM_UPDATE_FAILED, "Parameter update failed");
                SdkLog.w("client param callback onFailed: code=" + safe.getResultCode()
                        + " msg=" + safe.getResultMessage());
                delegate.onFailed(safe);
            }
        }

        @Override
        public void failLocally(String code, String message) {
            if (finished.compareAndSet(false, true)) {
                activeCalls.remove(this);
                SdkLog.w("client param callback local failure: code=" + code + " msg=" + message);
                delegate.onFailed(BaseResponse.failure(code, message));
            }
        }
    }

    /** Seam for binding to the AIDL service, enabling pure JVM unit tests. */
    interface ServiceConnector {

        interface Callbacks {
            void onConnected(IEmvTerminalService service);

            void onDisconnected(String reason);
        }

        /** Returns {@code null} when bind started successfully, or an error description otherwise. */
        @Nullable
        String bind(Callbacks callbacks);

        void unbind();
    }

    private static final class AndroidServiceConnector implements ServiceConnector {

        private final Context appContext;
        @Nullable
        private final String serverPackage;
        @Nullable
        private ServiceConnection activeConnection;

        AndroidServiceConnector(Context appContext, @Nullable String serverPackage) {
            this.appContext = appContext;
            this.serverPackage = serverPackage;
        }

        @Nullable
        @Override
        public synchronized String bind(Callbacks callbacks) {
            Intent explicitIntent = resolveExplicitIntent();
            if (explicitIntent == null) {
                SdkLog.e("connector: no service resolved for action=" + EmvSdkConstants.SERVICE_ACTION
                        + (serverPackage != null ? " package=" + serverPackage : ""));
                return "EMV terminal service APK is not installed or not visible";
            }
            SdkLog.i("connector: binding to " + explicitIntent.getComponent());
            ServiceConnection conn = new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName name, IBinder binder) {
                    SdkLog.i("connector: onServiceConnected " + name);
                    IEmvTerminalService svc = IEmvTerminalService.Stub.asInterface(binder);
                    if (svc == null) {
                        callbacks.onDisconnected("Received invalid service binder");
                        return;
                    }
                    callbacks.onConnected(svc);
                }

                @Override
                public void onServiceDisconnected(ComponentName name) {
                    SdkLog.w("connector: onServiceDisconnected " + name);
                    callbacks.onDisconnected("EMV terminal service disconnected");
                }

                @Override
                public void onBindingDied(ComponentName name) {
                    SdkLog.w("connector: onBindingDied " + name);
                    callbacks.onDisconnected("EMV terminal service binding died");
                }

                @Override
                public void onNullBinding(ComponentName name) {
                    SdkLog.w("connector: onNullBinding " + name);
                    callbacks.onDisconnected("EMV terminal service refused binding (null binder)");
                }
            };
            try {
                boolean started = appContext.bindService(explicitIntent, conn, Context.BIND_AUTO_CREATE);
                if (!started) {
                    SdkLog.e("connector: bindService returned false for " + explicitIntent.getComponent());
                    return "bindService returned false — check permission "
                            + EmvSdkConstants.PERMISSION_USE_SERVICE;
                }
                activeConnection = conn;
                return null;
            } catch (SecurityException e) {
                SdkLog.e("connector: SecurityException binding to service (check signature permission)", e);
                return "Permission denied binding to EMV terminal service: " + e.getMessage();
            } catch (RuntimeException e) {
                SdkLog.e("connector: RuntimeException binding to service", e);
                return "Failed to bind to EMV terminal service: " + e.getMessage();
            }
        }

        @Override
        public synchronized void unbind() {
            if (activeConnection != null) {
                try {
                    appContext.unbindService(activeConnection);
                } catch (IllegalArgumentException ignored) {
                }
                activeConnection = null;
            }
        }

        @Nullable
        private Intent resolveExplicitIntent() {
            Intent queryIntent = new Intent(EmvSdkConstants.SERVICE_ACTION);
            if (serverPackage != null && !serverPackage.isEmpty()) {
                queryIntent.setPackage(serverPackage);
            }
            PackageManager pm = appContext.getPackageManager();
            List<ResolveInfo> services = pm.queryIntentServices(queryIntent, 0);
            if (services == null || services.isEmpty()) {
                return null;
            }
            ResolveInfo match = services.get(0);
            if (match.serviceInfo == null) {
                return null;
            }
            Intent explicit = new Intent(EmvSdkConstants.SERVICE_ACTION);
            explicit.setComponent(new ComponentName(
                    match.serviceInfo.packageName, match.serviceInfo.name));
            return explicit;
        }
    }
}
