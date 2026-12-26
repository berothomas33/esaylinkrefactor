package com.emvenhance.vendor.pax;

import androidx.annotation.NonNull;
import com.emvenhance.core.host.AuthResult;
import com.emvenhance.core.host.CommunicationBehavior;
import com.emvenhance.core.transaction.TransactionConfig;
import io.reactivex.rxjava3.core.Single;

/**
 * PaxTerminal's default {@link CommunicationBehavior}. The bank conversation belongs to the app
 * that uses the SDK: every SDK transaction passes its own (HostBridge), so this is only a
 * fail-fast placeholder if one is ever forgotten.
 *
 * <p>It must not build a :network client: that needs {@code EnvironmentProvider.setBaseUrl()},
 * which only the demo app calls. momkn_card_acceptance never does, so building one here made
 * {@code TerminalFactory.create} throw on its first {@code getInstance()} (error 5016 there).
 */
final class UnsupportedHostCommunication implements CommunicationBehavior {

    @Override
    public Single<AuthResult> connectToHost(@NonNull TransactionConfig config) {
        return Single.error(new IllegalStateException(
                "No host communication configured; pass a per-transaction CommunicationBehavior"));
    }

    @Override
    public Single<AuthResult> resendWithPin(@NonNull TransactionConfig config) {
        return Single.error(new IllegalStateException(
                "No host communication configured; pass a per-transaction CommunicationBehavior"));
    }

    @Override
    public boolean closesAtHost() {
        return false;
    }
}
