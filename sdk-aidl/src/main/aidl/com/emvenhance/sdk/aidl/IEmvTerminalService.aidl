package com.emvenhance.sdk.aidl;

import com.emvenhance.sdk.aidl.ITransactionCallback;
import com.emvenhance.sdk.aidl.IUpdateParameterCallback;
import com.emvenhance.sdk.dto.CompleteTransRequest;
import com.emvenhance.sdk.dto.TransRequest;
import com.emvenhance.sdk.dto.UpdateParameterRequest;

/**
 * Primary Binder interface exposed by the EMV terminal server APK (EasyLink replacement).
 * Matches the 3-method EMV runner lifecycle used by {@code momkn_card_acceptance} plus
 * cancellation and busy-state checks.
 */
interface IEmvTerminalService {

    /**
     * Starts card search and EMV processing up to online authorization (or Mastercard Single Tap
     * online PIN capture when {@code processingCode} is {@code "03"}).
     * For chip ({@code INSERT}), the terminal holds the session open until
     * {@link #completeTransaction} or {@link #cancelTransaction} is called.
     * For contactless ({@code CLSS}) and magstripe ({@code MAG}), the terminal releases immediately
     * after delivering {@code onSuccess}.
     */
    void startTransaction(in TransRequest request, ITransactionCallback callback);

    /**
     * Feeds the acquiring host's authorization response (tags 8A / 91 / 71 / 72, authCode) back
     * into an open chip transaction to execute 2nd GENERATE AC and issuer script processing.
     */
    void completeTransaction(in CompleteTransRequest request, ITransactionCallback callback);

    /**
     * Applies EMV and contactless parameter XML files from a folder path or zip file descriptor.
     */
    void updateParameterFiles(in UpdateParameterRequest request, IUpdateParameterCallback callback);

    /**
     * Cancels any active card search, transaction, or pending chip completion cleanly.
     */
    void cancelTransaction();

    /**
     * Returns {@code true} if a transaction is currently active on the terminal.
     */
    boolean isTerminalBusy();
}
