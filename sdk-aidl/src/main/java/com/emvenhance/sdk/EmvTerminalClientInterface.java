package com.emvenhance.sdk;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.sdk.callback.ConnectionListener;
import com.emvenhance.sdk.callback.TransactionCallback;
import com.emvenhance.sdk.callback.UpdateParameterCallback;
import com.emvenhance.sdk.dto.CompleteTransRequest;
import com.emvenhance.sdk.dto.TransRequest;
import com.emvenhance.sdk.dto.UpdateParameterRequest;

/**
 * The EMV terminal API the host app (e.g. {@code momkn_card_acceptance}) calls in its own
 * process. Get it from {@link EmvTerminalClient#getInstance(android.content.Context)}.
 */
public interface EmvTerminalClientInterface {

    void startTransaction(@NonNull TransRequest request, @NonNull TransactionCallback callback);

    void completeTransaction(@NonNull CompleteTransRequest request,
            @NonNull TransactionCallback callback);

    void updateParameterFiles(@NonNull UpdateParameterRequest request,
            @NonNull UpdateParameterCallback callback);

    void cancelTransaction();

    boolean isTerminalBusy();

    /** Always {@code true}: the terminal runs in the host's process. Kept for existing callers. */
    boolean isConnected();

    /** Calls {@code onConnected()} at once: there is nothing to bind. Kept for existing callers. */
    void connect(@Nullable ConnectionListener listener);

    /** Cancels any active transaction and pending parameter jobs. */
    void disconnect();
}
