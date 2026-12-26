package com.emvenhance.core.host;

import android.util.Log;
import com.emvenhance.core.transaction.TransactionConfig;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Single;

public final class HostDefaults {

    private HostDefaults() {
    }

    public static CommunicationBehavior approveAlways() {
        return new CommunicationBehavior() {
            @Override
            public Single<AuthResult> connectToHost(TransactionConfig config) {
                return Single.fromCallable(() -> {
                    Thread.sleep(400);
                    return AuthResult.approved("123456", "00", null, null);
                });
            }

            @Override
            public Single<AuthResult> resendWithPin(TransactionConfig config) {
                return Single.fromCallable(() -> {
                    Thread.sleep(400);
                    return AuthResult.approved("123456", "00", null, null);
                });
            }
        };
    }

    public static PrinterBehavior logPrinter(String tag) {
        return lines -> Completable.fromAction(() -> {
            for (String line : lines) {
                Log.i(tag, line);
            }
        });
    }
}
