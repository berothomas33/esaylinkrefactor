package com.emvenhance.sdk.callback;

import androidx.annotation.NonNull;
import com.emvenhance.sdk.dto.BaseResponse;
import com.emvenhance.sdk.dto.TransResponse;

/**
 * Callback for {@code startTransaction} and {@code completeTransaction}.
 * Mirrors EasyLink's {@code TransactionCallback}. Callers that also want step notifications can
 * additionally implement {@link TransactionStepListener}.
 */
public interface TransactionCallback {

    void onSuccess(@NonNull TransResponse response);

    void onFailure(@NonNull BaseResponse error);
}
