package com.emvenhance.sdk.aidl;

import com.emvenhance.sdk.dto.BaseResponse;
import com.emvenhance.sdk.dto.UpdateParameterReport;

/**
 * Asynchronous callback invoked by the EMV terminal service when {@code updateParameterFiles} ends.
 */
oneway interface IUpdateParameterCallback {

    void onUpdateDone(in UpdateParameterReport report);

    void onFailed(in BaseResponse error);
}
