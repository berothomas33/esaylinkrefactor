package com.emvenhance.vendor.pax;

import androidx.annotation.NonNull;
import com.emvenhance.core.host.AuthResult;
import com.emvenhance.core.host.CommunicationBehavior;
import com.emvenhance.core.transaction.TransactionConfig;
import io.reactivex.rxjava3.core.Single;

/**
 * Default {@link CommunicationBehavior} for the AAR build, where the host conversation belongs to
 * the integrating app: every transaction passes an explicit per-transaction override, so this is
 * only a fail-fast placeholder if one is ever forgotten.
 */
final class UnsupportedHostCommunication implements CommunicationBehavior {

    @Override
    public Single<AuthResult> connectToHost(@NonNull TransactionConfig config) {
        return Single.error(new IllegalStateException(
                "No host communication configured; pass a per-transaction CommunicationBehavior"));
    }

    @Override
    public boolean closesAtHost() {
        return false;
    }
}
