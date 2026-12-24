package com.emvenhance.core.host;

import com.emvenhance.core.transaction.TransactionConfig;
import io.reactivex.rxjava3.core.Completable;

/**
 * Closes a request at the host after the transaction's decision: an acknowledgement when the host
 * and the card both approved, a reversal when the host approved and the transaction did not
 * complete. When to close is the transaction's ({@code PosTerminal.Transaction}: the decision and
 * {@code ENDING}); how is this interface's.
 *
 * <p>Given to {@code PosTerminal.startTransaction(config, communication, closing)} only by an app
 * whose bank conversation goes through the terminal (the demo APK's {@code :network}). The SDK
 * gives none: its host app sends its own confirmation and reversal, so the terminal sends nothing
 * and shows no closing step.
 */
public interface HostClosing {

    Completable acknowledge(TransactionConfig sent);

    Completable reverse(TransactionConfig sent);
}
