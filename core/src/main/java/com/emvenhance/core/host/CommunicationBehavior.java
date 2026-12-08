package com.emvenhance.core.host;

import com.emvenhance.core.transaction.TransactionConfig;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Single;

public interface CommunicationBehavior {

    Single<AuthResult> connectToHost(TransactionConfig config);

    default Completable acknowledge(TransactionConfig sent) {
        return Completable.complete();
    }

    default Completable reverse(TransactionConfig sent) {
        return Completable.complete();
    }

    /**
     * Whether the terminal itself closes approved requests at the host (acknowledge / reverse).
     * {@code false} when someone else owns the host conversation — e.g. an external POS app
     * over AIDL, which sends its own confirmation or reversal — so the terminal must not run,
     * or report, a closing step that never reaches any host.
     */
    default boolean closesAtHost() {
        return true;
    }
}
