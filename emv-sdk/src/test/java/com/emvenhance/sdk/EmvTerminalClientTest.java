package com.emvenhance.sdk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public class EmvTerminalClientTest {

    @Test
    public void queuesStartTransactionUntilConnectedAndDeliversOneShotSuccess() throws Exception {
        FakeConnector connector = new FakeConnector();
        FakeTerminalService service = new FakeTerminalService();
        EmvTerminalClient client = new EmvTerminalClient(connector, 2_000L);

        List<String> steps = new ArrayList<>();
        AtomicInteger successCount = new AtomicInteger();
        AtomicReference<TransResponse> received = new AtomicReference<>();

        TransRequest req = new TransRequest();
        req.setAmount("15000");
        req.setProcessingCode(EmvSdkConstants.PROC_CODE_SALE);

        client.startTransaction(req, new TransactionCallback() {
            @Override
            public void onStep(@NonNull String step, @Nullable String message) {
                steps.add(step);
            }

            @Override
            public void onSuccess(@NonNull TransResponse response) {
                successCount.incrementAndGet();
                received.set(response);
            }

            @Override
            public void onFailure(@NonNull BaseResponse error) {
                throw new AssertionError("Unexpected failure: " + error.getResultMessage());
            }
        });

        assertFalse(client.isConnected());
        assertEquals(1, connector.bindCalls);

        connector.callbacks.onConnected(service);
        assertTrue(client.isConnected());
        assertNotNull(service.lastStartCallback);

        service.lastStartCallback.onStep("WAITING_FOR_CARD", "Tap or insert card");
        TransResponse ok = new TransResponse();
        ok.setResultCode(ResultCode.SUCCESS);
        ok.setPan("4111111111111111");
        service.lastStartCallback.onSuccess(ok);
        // Second delivery must be ignored by one-shot guard
        service.lastStartCallback.onSuccess(ok);
        service.lastStartCallback.onFailure(BaseResponse.failure("999", "late"));

        assertEquals(1, steps.size());
        assertEquals("WAITING_FOR_CARD", steps.get(0));
        assertEquals(1, successCount.get());
        assertEquals("4111111111111111", received.get().getPan());
    }

    @Test
    public void failsClosedImmediatelyWhenServiceCannotBind() {
        FakeConnector connector = new FakeConnector();
        connector.immediateBindError = "Service APK not installed";
        EmvTerminalClient client = new EmvTerminalClient(connector, 2_000L);

        AtomicReference<BaseResponse> errorRef = new AtomicReference<>();
        client.startTransaction(new TransRequest(), new TransactionCallback() {
            @Override
            public void onSuccess(@NonNull TransResponse response) {
                throw new AssertionError("Expected failure");
            }

            @Override
            public void onFailure(@NonNull BaseResponse error) {
                errorRef.set(error);
            }
        });

        assertNotNull(errorRef.get());
        assertEquals(ResultCode.SERVICE_NOT_CONNECTED, errorRef.get().getResultCode());
    }

    @Test
    public void failsQueuedCallWhenBindTimesOut() throws Exception {
        FakeConnector connector = new FakeConnector();
        EmvTerminalClient client = new EmvTerminalClient(connector, 80L);

        CountDownLatch failed = new CountDownLatch(1);
        AtomicReference<BaseResponse> errorRef = new AtomicReference<>();

        client.startTransaction(new TransRequest(), new TransactionCallback() {
            @Override
            public void onSuccess(@NonNull TransResponse response) {
            }

            @Override
            public void onFailure(@NonNull BaseResponse error) {
                errorRef.set(error);
                failed.countDown();
            }
        });

        assertTrue("Expected bind timeout failure", failed.await(2, TimeUnit.SECONDS));
        assertEquals(ResultCode.SERVICE_NOT_CONNECTED, errorRef.get().getResultCode());
        assertTrue(connector.unbindCalls >= 1);
    }

    @Test
    public void failsInFlightTransactionAndParamUpdateWhenServiceDisconnects() {
        FakeConnector connector = new FakeConnector();
        FakeTerminalService service = new FakeTerminalService();
        EmvTerminalClient client = new EmvTerminalClient(connector, 2_000L);

        AtomicInteger disconnectEvents = new AtomicInteger();
        client.connect(new ConnectionListener() {
            @Override
            public void onConnected() {
            }

            @Override
            public void onDisconnected() {
                disconnectEvents.incrementAndGet();
            }
        });
        connector.callbacks.onConnected(service);

        AtomicReference<BaseResponse> txError = new AtomicReference<>();
        AtomicReference<BaseResponse> paramError = new AtomicReference<>();

        client.completeTransaction(new CompleteTransRequest(), new TransactionCallback() {
            @Override
            public void onSuccess(@NonNull TransResponse response) {
            }

            @Override
            public void onFailure(@NonNull BaseResponse error) {
                txError.set(error);
            }
        });
        client.updateParameterFiles(new UpdateParameterRequest("/sdcard/Easylink/param/"),
                new UpdateParameterCallback() {
                    @Override
                    public void onUpdateDone(@NonNull UpdateParameterReport report) {
                    }

                    @Override
                    public void onFailed(@NonNull BaseResponse error) {
                        paramError.set(error);
                    }
                });

        connector.callbacks.onDisconnected("Server crashed");

        assertFalse(client.isConnected());
        assertEquals(1, disconnectEvents.get());
        assertNotNull(txError.get());
        assertEquals(ResultCode.REMOTE_ERROR, txError.get().getResultCode());
        assertNotNull(paramError.get());
        assertEquals(ResultCode.REMOTE_ERROR, paramError.get().getResultCode());
    }

    @Test
    public void translatesRemoteExceptionToRemoteError() {
        FakeConnector connector = new FakeConnector();
        FakeTerminalService service = new FakeTerminalService();
        service.throwRemoteOnStart = true;
        EmvTerminalClient client = new EmvTerminalClient(connector, 2_000L);

        client.connect(null);
        connector.callbacks.onConnected(service);

        AtomicReference<BaseResponse> errorRef = new AtomicReference<>();
        client.startTransaction(new TransRequest(), new TransactionCallback() {
            @Override
            public void onSuccess(@NonNull TransResponse response) {
            }

            @Override
            public void onFailure(@NonNull BaseResponse error) {
                errorRef.set(error);
            }
        });

        assertNotNull(errorRef.get());
        assertEquals(ResultCode.REMOTE_ERROR, errorRef.get().getResultCode());
    }

    @Test
    public void forwardsCancelBusyAndParamUpdateSuccess() throws Exception {
        FakeConnector connector = new FakeConnector();
        FakeTerminalService service = new FakeTerminalService();
        service.busy = true;
        EmvTerminalClient client = new EmvTerminalClient(connector, 2_000L);

        client.connect(null);
        connector.callbacks.onConnected(service);

        assertTrue(client.isTerminalBusy());
        client.cancelTransaction();
        assertEquals(1, service.cancelCalls);

        AtomicReference<UpdateParameterReport> reportRef = new AtomicReference<>();
        client.updateParameterFiles(new UpdateParameterRequest("/sdcard/Easylink/param/"),
                new UpdateParameterCallback() {
                    @Override
                    public void onUpdateDone(@NonNull UpdateParameterReport report) {
                        reportRef.set(report);
                    }

                    @Override
                    public void onFailed(@NonNull BaseResponse error) {
                        throw new AssertionError("Unexpected param failure");
                    }
                });

        assertNotNull(service.lastParamCallback);
        service.lastParamCallback.onUpdateDone(
                new UpdateParameterReport(ResultCode.SUCCESS, "Updated"));

        assertNotNull(reportRef.get());
        assertTrue(reportRef.get().isSuccess());
        assertEquals("Updated", reportRef.get().getResultMessage());
    }

    @Test
    public void rejectsNullRequestWithInvalidRequestCode() {
        EmvTerminalClient client = new EmvTerminalClient(new FakeConnector(), 1_000L);
        AtomicReference<BaseResponse> errorRef = new AtomicReference<>();

        client.startTransaction(null, new TransactionCallback() {
            @Override
            public void onSuccess(@NonNull TransResponse response) {
            }

            @Override
            public void onFailure(@NonNull BaseResponse error) {
                errorRef.set(error);
            }
        });

        assertNotNull(errorRef.get());
        assertEquals(ResultCode.INVALID_REQUEST, errorRef.get().getResultCode());
    }

    private static final class FakeConnector implements EmvTerminalClient.ServiceConnector {
        @Nullable
        String immediateBindError;
        int bindCalls;
        int unbindCalls;
        @Nullable
        Callbacks callbacks;

        @Nullable
        @Override
        public String bind(Callbacks callbacks) {
            bindCalls++;
            this.callbacks = callbacks;
            return immediateBindError;
        }

        @Override
        public void unbind() {
            unbindCalls++;
        }
    }

    private static final class FakeTerminalService implements IEmvTerminalService {
        boolean throwRemoteOnStart;
        boolean busy;
        int cancelCalls;
        @Nullable
        ITransactionCallback lastStartCallback;
        @Nullable
        ITransactionCallback lastCompleteCallback;
        @Nullable
        IUpdateParameterCallback lastParamCallback;

        @Override
        public void startTransaction(TransRequest request, ITransactionCallback callback)
                throws RemoteException {
            if (throwRemoteOnStart) {
                throw new RemoteException("Binder dead");
            }
            this.lastStartCallback = callback;
        }

        @Override
        public void completeTransaction(CompleteTransRequest request,
                ITransactionCallback callback) {
            this.lastCompleteCallback = callback;
        }

        @Override
        public void updateParameterFiles(UpdateParameterRequest request,
                IUpdateParameterCallback callback) {
            this.lastParamCallback = callback;
        }

        @Override
        public void cancelTransaction() {
            cancelCalls++;
        }

        @Override
        public boolean isTerminalBusy() {
            return busy;
        }

        @Override
        public IBinder asBinder() {
            return null;
        }
    }
}
