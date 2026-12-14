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
 * Public API of the EMV terminal for host POS apps (e.g. {@code momkn_card_acceptance}), obtained
 * from {@link EmvTerminalClient#getInstance(android.content.Context)}.
 *
 * <p>The terminal runs in the host's process, so {@link #isConnected()} is always {@code true} and
 * {@link #connect} / {@link #disconnect} are kept only for EasyLink call-site compatibility.
 */
public interface EmvTerminalClientInterface {

    void startTransaction(@NonNull TransRequest request, @NonNull TransactionCallback callback);

    void completeTransaction(@NonNull CompleteTransRequest request,
            @NonNull TransactionCallback callback);

    void updateParameterFiles(@NonNull UpdateParameterRequest request,
            @NonNull UpdateParameterCallback callback);

    void cancelTransaction();

    boolean isTerminalBusy();

    boolean isConnected();

    void connect(@Nullable ConnectionListener listener);

    void disconnect();
}
