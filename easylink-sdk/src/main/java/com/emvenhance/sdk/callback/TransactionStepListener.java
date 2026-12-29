package com.emvenhance.sdk.callback;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Optional step-progress listener. A {@link TransactionCallback} implementation may also implement
 * this interface to receive card-search and EMV step notifications.
 *
 * <p>Kept separate from {@link TransactionCallback} (instead of a Java 8 {@code default} method)
 * so host library modules linking the SDK AAR with {@code compileOnly} under {@code minSdk < 24}
 * do not hit D8 default-method desugaring {@link AbstractMethodError}s.
 */
public interface TransactionStepListener {

    /** Progress notification emitted during card search and EMV steps. */
    void onStep(@NonNull String step, @Nullable String message);
}
