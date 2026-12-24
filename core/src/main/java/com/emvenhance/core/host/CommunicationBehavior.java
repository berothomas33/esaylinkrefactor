package com.emvenhance.core.host;

import com.emvenhance.core.transaction.TransactionConfig;
import io.reactivex.rxjava3.core.Single;

/**
 * The way to the bank for one transaction: the request goes out, the answer comes back. Closing
 * an approved request afterwards (acknowledgement / reversal) is not here: see {@link HostClosing}.
 */
public interface CommunicationBehavior {

    Single<AuthResult> connectToHost(TransactionConfig config);
}
