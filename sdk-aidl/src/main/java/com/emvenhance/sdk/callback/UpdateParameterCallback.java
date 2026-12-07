package com.emvenhance.sdk.callback;

import androidx.annotation.NonNull;
import com.emvenhance.sdk.dto.BaseResponse;
import com.emvenhance.sdk.dto.UpdateParameterReport;

/**
 * Callback for {@code updateParameterFiles}.
 * Mirrors EasyLink's {@code UpdateParameterCallback}.
 */
public interface UpdateParameterCallback {

    void onUpdateDone(@NonNull UpdateParameterReport report);

    void onFailed(@NonNull BaseResponse error);
}
