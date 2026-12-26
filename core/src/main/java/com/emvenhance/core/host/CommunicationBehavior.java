package com.emvenhance.core.host;

import com.emvenhance.core.transaction.TransactionConfig;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Single;

public interface CommunicationBehavior {

    /** The online request: the first send of the sale. */
    Single<AuthResult> connectToHost(TransactionConfig config);

    /**
     * Mastercard Single Tap: the host answered the first send "PIN required", so the same sale goes
     * again, now with the PIN — the same request and id. The terminal calls it once, right after
     * that answer, and never for a first send.
     */
    Single<AuthResult> resendWithPin(TransactionConfig config);

    default Completable acknowledge(TransactionConfig sent) {
        return Completable.complete();
    }

    default Completable reverse(TransactionConfig sent) {
        return Completable.complete();
    }

    /**
     * Whether the terminal itself closes approved requests at the host (acknowledge / reverse).
     * {@code false} when someone else owns the host conversation — e.g. the app that uses the
     * SDK and sends its own confirmation or reversal — so the terminal must not run,
     * or report, a closing step that never reaches any host.
     */
    default boolean closesAtHost() {
        return true;
    }
}
