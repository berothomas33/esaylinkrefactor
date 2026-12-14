package com.emvenhance.sdk.aidl;

import com.emvenhance.sdk.dto.BaseResponse;
import com.emvenhance.sdk.dto.TransResponse;

/**
 * Asynchronous callback invoked by the EMV terminal service during and at the end of
 * {@code startTransaction} / {@code completeTransaction}.
 * Marked {@code oneway} so a slow client cannot block the terminal's transaction thread.
 */
oneway interface ITransactionCallback {

    void onStep(String step, String message);

    void onSuccess(in TransResponse response);

    void onFailure(in BaseResponse error);
}
