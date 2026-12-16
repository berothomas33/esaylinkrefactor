package com.emvenhance.sdk.callback;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.sdk.dto.BaseResponse;
import com.emvenhance.sdk.dto.TransResponse;

/**
 * Callback for {@code startTransaction} and {@code completeTransaction}.
 * Mirrors EasyLink's {@code TransactionCallback} with an optional default {@link #onStep} hook.
 */
public interface TransactionCallback {

    /**
     * Optional progress notification emitted during card search and EMV steps.
     */
    default void onStep(@NonNull String step, @Nullable String message) {
    }

    void onSuccess(@NonNull TransResponse response);

    void onFailure(@NonNull BaseResponse error);
}
