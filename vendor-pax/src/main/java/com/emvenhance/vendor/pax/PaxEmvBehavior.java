package com.emvenhance.vendor.pax;

import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.emv.Field55;
import com.emvenhance.core.emv.PinEnterMode;
import com.emvenhance.core.card.CardPresence;
import com.emvenhance.core.emv.EmvTransResult;
import com.emvenhance.core.emv.EmvTransactionResult;
import com.emvenhance.core.card.EntryMethod;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.util.EasyLog;
import com.emvenhance.core.emv.EmvStep;
import com.emvenhance.core.transaction.TransactionStep;
import com.emvenhance.core.transaction.TransactionStepEvent;
import com.emvenhance.core.host.AuthResult;
import com.emvenhance.core.cardholder.AbstractAppSelectDialog;
import com.emvenhance.core.terminal.AbstractEmvBehavior;
import com.emvenhance.emvflow.device.EmvDeviceImpl;
import com.emvenhance.emvflow.runtime.EmvFlowRuntime;
import com.pax.configservice.impl.EmvParamService;
import com.pax.bizentity.entity.SearchMode;
import com.pax.bizlib.card.TrackUtils;
import com.pax.commonlib.currency.CurrencyConverter;
import com.pax.commonlib.utils.ConvertUtils;
import com.pax.commonlib.utils.LogUtils;
import com.pax.emvbase.constant.EmvConstant;
import com.pax.emvbase.constant.TagsTable;
import com.pax.emvbase.param.EmvProcessParam;
import com.pax.emvbase.param.EmvTransParam;
import com.emvenhance.vendor.pax.PaxKernelSession.PinRequest;
import com.pax.emvbase.process.contact.CandidateAID;
import com.pax.emvbase.process.contact.IContactCallback;
import com.pax.emvbase.process.contactless.IContactlessCallback;
import com.pax.emvbase.process.entity.EOnlineResult;
import com.pax.emvbase.process.entity.IssuerRspData;
import com.pax.emvbase.process.entity.OnlineResultWrapper;
import com.pax.emvbase.process.entity.TransResult;
import com.pax.emvbase.process.enums.CvmResultEnum;
import com.pax.emvbase.process.enums.TransResultEnum;
import com.pax.emvlib.dpas.contact.ContactProcess;
import com.pax.jemv.clcommon.RetCode;
import com.pax.jemv.device.DeviceManager;
import com.pax.poslib.gl.convert.ConvertHelper;
import com.pax.poslib.model.ModelInfo;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class PaxEmvBehavior extends AbstractEmvBehavior
        implements IContactCallback, IContactlessCallback {

    private static final String TAG = "PaxEmvBehavior";


    private static final int MAX_TAP_RETRIES = 3;

    private static final int ICC_APP_SELECT_MAX_ATTEMPTS = 3;
    private static final long ICC_POWER_SETTLE_MS = 200L;

    private static final int TAG_SELECTED_AID = 0x84;

    private final PaxKernel kernel;

    private final PaxCardSearch cardSearch;

    private boolean clsLastNeedSeePhone;

    private volatile PaxKernelSession tx = new PaxKernelSession();

    private volatile boolean pendingFallback;

    private final SingleTapPan lastTap = new SingleTapPan();

    /** 9F21 for this transaction, as handed to the kernels in preTransProcess. */
    @Nullable
    private volatile byte[] transTime;

    private final PaxPinEntry pinEntry;

    public PaxEmvBehavior(PaxKernel kernel, PaxPinEntry pinEntry) {
        this.kernel = kernel;
        this.pinEntry = pinEntry;
        this.cardSearch = new PaxCardSearch(kernel, () -> !isRunning());
    }

    @Override
    public void onTerminalInitialization(TransactionConfig config) {
        tx = new PaxKernelSession();
        tx.fallbackAttempt = pendingFallback;
        pendingFallback = false;
        EmvDeviceImpl.getInstance().setApduTrace(engine().apduTrace());
        applyRequestedCurrency(config);
        // Every start uses the last tap up: a "03" gets it once, any other start drops it
        String tapPan = lastTap.take();
        if (config.isPinOnly()) {
            if (tapPan == null) {
                ez("6.0", "Single Tap: no contactless card before this PIN request — refused");
                finishError("Single Tap: no contactless card before this PIN request");
                return;
            }
            runExternalSingleTapPin(config, tapPan);
            return;
        }
        if (!prepareKernel(config)) {
            finishError("Terminal initialization failed");
            return;
        }
        searchCard();
    }

    /**
     * External-host Mastercard Single Tap ({@code processingCode = "03"}): prompts the PED for
     * the online PIN under the caller's key index using the PAN from the preceding contactless
     * sale (no second tap), then delivers the encrypted PIN block through {@link #askTheBank()}.
     * The PAN is this transaction's from here ({@code tx.singleTapPan}, read by the PIN pad);
     * {@link SingleTapPan} already forgot it, so a second "03" for the same tap is refused.
     */
    private void runExternalSingleTapPin(TransactionConfig config, String pan) {
        try {
            EmvFlowRuntime.init(EmvFlowRuntime.getApp());
        } catch (Throwable t) {
            LogUtils.e(TAG, "EmvFlowRuntime.init failed for Single Tap PIN", t);
        }
        if (!EmvFlowRuntime.isReady()) {
            finishError("Neptune DAL is not ready — cannot enter PIN");
            return;
        }
        tx.singleTapPan = pan;
        ez("6.0", "Single Tap: PIN only for pan=" + EasyLog.pan(pan) + ", no card read");
        publish(TransactionStepEvent.of(TransactionStep.SINGLE_TAP_PIN_REQUIRED,
                "Enter online PIN"));
        int ret = onCardHolderPwd(true, false, 0, null);
        ez("6.0", "Single Tap: PIN entry ret=" + ret
                + " pinBlock=" + (tx.lastOnlinePinBlock != null ? "yes" : "no"));
        if (ret != RetCode.EMV_OK || tx.lastOnlinePinBlock == null) {
            finishError("Online PIN not entered — cancelled or timed out");
            return;
        }
        String pinBlockHex = ConvertUtils.bcd2Str(tx.lastOnlinePinBlock,
                tx.lastOnlinePinBlock.length);
        EmvTransactionResult result = new EmvTransactionResult.Builder()
                .pan(pan)
                .maskedPan(PaxCardData.maskPan(pan))
                .pinBlock(pinBlockHex)
                .hasPin(true)
                .pinEnterMode(PinEnterMode.ONLINE)
                .emvResult(EmvTransResult.EMV_ONLINE_REQUEST)
                .entryMethod(EntryMethod.CONTACTLESS)
                .build();
        activeConfig = config.withPan(pan)
                .withOnlinePinBlock(pinBlockHex)
                .withEmvResult(result);
        askTheBank();
        AuthResult answer = bankAnswer();
        if (answer != null && answer.isApproved()) {
            finishApproved("SINGLE TAP PIN CAPTURED");
        } else {
            finishDeclined(answer != null && answer.getMessage() != null
                    ? answer.getMessage() : "DECLINED");
        }
    }

    private static void applyRequestedCurrency(TransactionConfig config) {
        String country = config.getCurrencyCountry();
        if (country == null || country.trim().isEmpty()) {
            return;
        }
        String language = config.getCurrencyLanguage();
        for (Locale locale : CurrencyConverter.getSupportedLocale()) {
            if (country.equalsIgnoreCase(locale.getCountry())
                    && (language == null || language.isEmpty()
                            || language.equalsIgnoreCase(locale.getLanguage()))) {
                CurrencyConverter.setDefCurrency(locale.getDisplayName(Locale.US));
                return;
            }
        }
    }

    @Override
    public void onSearchCard(TransactionConfig config, @Nullable CardPresence card) {
        cardSearch.search(config, cardSearchListener(), engine().apduTrace());
    }

    @Override
    public void cancelCardSearch() {
        cardSearch.stop();
    }

    @Override
    public void onApplicationSelection(TransactionConfig config, CardPresence card) {
        if (card.isChip()) {
            runContactAppSelect();
            return;
        }
        if (card.isContactless()) {
            runContactlessAppSelect();
            return;
        }
        goToStep(EmvStep.READ_APPLICATION_DATA);
    }

    @Override
    public void onReadApplicationData(TransactionConfig config, CardPresence card) {
        if (card.isManual()) {
            String pan = card.getManualPan() != null ? card.getManualPan() : "";
            if (pan.isEmpty()) {
                finishError("Manual entry requires a PAN");
                return;
            }
            publish(TransactionStepEvent.builder(TransactionStep.CARD_READ)
                    .put(TransactionStepEvent.KEY_PAN, pan)
                    .put(TransactionStepEvent.KEY_ISSUER_NAME, "MANUAL")
                    .put(TransactionStepEvent.KEY_CARDHOLDER_NAME, "")
                    .put(TransactionStepEvent.KEY_MODE, card.getModeLabel())
                    .build());
            goToStep(EmvStep.ONLINE_AUTHORIZATION, "manual");
            return;
        }
        if (card.isMagstripe()) {
            String track2 = card.getTrack2() != null ? card.getTrack2() : "";
            String pan = PaxCardData.panFromTrack2(track2);
            publish(TransactionStepEvent.builder(TransactionStep.CARD_READ)
                    .put(TransactionStepEvent.KEY_PAN, pan)
                    .put(TransactionStepEvent.KEY_ISSUER_NAME, "MAG")
                    .put(TransactionStepEvent.KEY_CARDHOLDER_NAME, "")
                    .put(TransactionStepEvent.KEY_MODE, card.getModeLabel())
                    .build());
            goToStep(EmvStep.ONLINE_AUTHORIZATION, "magstripe");
            return;
        }
        if (card.isChip()) {
            runContactReadAppData();
        }
        if (card.isContactless() && kernel.contactless.supportsGranularSteps()) {
            runContactlessReadAppData();
        }
    }

    @Override
    public void onOnlineAuthorization(TransactionConfig config, CardPresence card) {
        askTheBank();
        if (card.isNonEmv()) {
            finishNonEmv(card);
        } else if (card.isContactless()) {
            runContactlessOnline();
        } else {
            runContactOnline();
        }
    }

    /**
     * Manual / swipe: no kernel, the bank's answer is the outcome. The readers close first, as
     * after a chip or a tap: the tracks (or the typed PAN) are already in memory, and the outcome
     * is reported only once the card is done.
     */
    private void finishNonEmv(CardPresence card) {
        PaxReaders.close(true);
        AuthResult answer = bankAnswer();
        if (answer != null && answer.isApproved()) {
            String msg = card.isManual() ? "MANUAL ONLINE APPROVED" : "MAG ONLINE APPROVED";
            finishApproved(msg);
        } else {
            finishDeclined(answer != null && answer.getMessage() != null
                    ? answer.getMessage() : "DECLINED");
        }
    }

    @Override
    public void onOfflineDataAuthentication(TransactionConfig config, CardPresence card) {
        if (card.isChip()) {
            runContactCardAuth();
        }
        if (card.isContactless()) {
            runContactlessCardAuth();
        }
    }

    @Override
    public void onProcessRestrictions(TransactionConfig config, CardPresence card) {
        if (card.isChip()) {
            runContactStartTransaction();
        }
        if (card.isContactless()) {
            runContactlessProcessRestrictions();
        }
    }

    @Override
    public int onWaitApplicationSelection(TransactionConfig config, CardPresence card) {
        return chooseApplication(tx.candidates);
    }

    @Override
    public int onFinalApplicationSelection(TransactionConfig config, CardPresence card) {
        return chooseApplication(tx.candidates);
    }

    /** The application chosen: the dialog's index, or the only one; USER_CANCEL with no answer. */
    private int chooseApplication(@Nullable List<CandidateAID> candList) {
        publish(TransactionStepEvent.of(TransactionStep.APPLICATION_SELECTED));
        int candidates = candList == null ? 0 : candList.size();
        if (!showsAppSelectDialog(candList)) {
            ez("4.2", "application: " + candidates + " candidate(s), first one, no dialog");
            return EmvConstant.ContactCallbackStatus.CONTACT_OK;
        }
        List<String> labels = PaxAppSelectDialog.labels(candList);
        ez("4.2", "application: " + candidates + " candidates " + labels + ", dialog shown");
        int index = new PaxAppSelectDialog().selectBlocking(labels, () -> !isRunning());
        if (index == AbstractAppSelectDialog.NO_ANSWER) {
            LogUtils.i(TAG, "Application not selected (timed out, cancelled or no screen)");
            EasyLog.w("4.2", "PAX", "application not selected (timed out, cancelled or no screen)");
            return EmvConstant.ContactCallbackStatus.USER_CANCEL;
        }
        ez("4.2", "application chosen: #" + index
                + (index >= 0 && index < labels.size() ? " " + labels.get(index) : ""));
        return index;
    }

    private static boolean showsAppSelectDialog(@Nullable List<CandidateAID> candList) {
        int candidates = candList == null ? 0 : candList.size();
        return candidates >= 2 || (BuildConfig.DEBUG && candidates >= 1);
    }

    @Override
    public void onSetTransactionData(TransactionConfig config, CardPresence card) {
        if (card.isChip()) {
            runContactSetTransactionData();
        }
        if (card.isContactless() && kernel.contactless.supportsGranularSteps()) {
            runContactlessSetTransactionData();
        }
    }

    @Override
    public int onCardholderVerification(TransactionConfig config, CardPresence card) {
        return enterPin(tx.pinRequest, config.getAmountMinor());
    }

    @Override
    public int onOfflinePinVerification(TransactionConfig config, CardPresence card) {
        return enterPin(tx.pinRequest, config.getAmountMinor());
    }

    @Override
    public void onTerminalRiskManagement(TransactionConfig config, CardPresence card) {
    }

    @Override
    public void onTerminalActionAnalysis(TransactionConfig config, CardPresence card) {
    }

    @Override
    public void onIssuerAuthentication(TransactionConfig config, CardPresence card) {
        if (card.isContactless()) {
            runContactlessIssuerAuthentication();
        } else {
            runContactIssuerAuthentication();
        }
    }

    @Override
    public void onScriptProcessing(TransactionConfig config, CardPresence card) {
        if (tx.pendingScripts != null) {
            processIssuerScripts();
        }
    }

    private void runContactlessAppSelect() {
        boolean proceed = false;
        try {
            DeviceManager.getInstance().setIDevice(EmvDeviceImpl.getInstance());
            LogUtils.d(TAG, "============ Contactless EMV: App Select ============");
            tx.clsCachedTrack2Data = null;
            resetTransactionSummary();
            kernel.contactless.registerClssProcessListener(this);
            tx.clsTransResult = kernel.contactless.selectApplication();
            int ret = tx.clsTransResult.getResultCode();
            LogUtils.d(TAG, "selectApplication ret=" + ret);
            markTryAgainOnCommunicationError(ret);
            proceed = ret == RetCode.EMV_OK && !isContactlessTransactionFinished();
        } catch (Exception e) {
            LogUtils.e(TAG, "contactless app select failed", e);
            finishError(errorText(e, "Contactless EMV app select failed"));
        } finally {
            if (!proceed) {
                finishContactlessStage();
            }
        }
        if (proceed) {
            advanceContactlessStage(firstStageAfterAppSelect());
        }
    }

    private void captureSummaryAfterCardRead() {
        try {
            captureTransactionSummary();
        } catch (Exception e) {
            LogUtils.e(TAG, "transaction summary failed", e);
        }
    }

    private EmvStep firstStageAfterAppSelect() {
        return kernel.contactless.supportsGranularSteps()
                ? EmvStep.SET_TRANSACTION_DATA
                : EmvStep.PROCESS_RESTRICTIONS;
    }

    private int reselectApplication() {
        LogUtils.d(TAG, "CLSS_RESELECT_APP — selecting the next candidate");
        engine().apduTrace().note("EMV", "kernel asked to reselect — next application");
        tx.clsTransResult = kernel.contactless.reselectApplication();
        int ret = tx.clsTransResult.getResultCode();
        LogUtils.d(TAG, "reselectApplication ret=" + ret);
        return ret;
    }

    private void runContactlessSetTransactionData() {
        boolean proceed = false;
        boolean reselected = false;
        try {
            LogUtils.d(TAG, "============ Contactless EMV: Set Transaction Data ============");
            tx.clsTransResult = kernel.contactless.setTransactionData();
            int ret = tx.clsTransResult.getResultCode();
            LogUtils.d(TAG, "setTransactionData ret=" + ret);
            if (ret == RetCode.CLSS_RESELECT_APP) {
                reselected = true;
                ret = reselectApplication();
            }
            markTryAgainOnCommunicationError(ret);
            proceed = ret == RetCode.EMV_OK && !isContactlessTransactionFinished();
        } catch (Exception e) {
            LogUtils.e(TAG, "contactless set transaction data failed", e);
            finishError(errorText(e, "Contactless EMV set transaction data failed"));
        } finally {
            if (!proceed) {
                finishContactlessStage();
            }
        }
        if (proceed) {
            if (reselected) {
                advanceContactlessStage(firstStageAfterAppSelect());
            } else {
                advanceContactlessStage(EmvStep.READ_APPLICATION_DATA);
            }
        }
    }

    private void runContactlessReadAppData() {
        boolean proceed = false;
        boolean reselected = false;
        try {
            LogUtils.d(TAG, "============ Contactless EMV: Read App Data ============");
            tx.clsTransResult = kernel.contactless.readApplicationData();
            int ret = tx.clsTransResult.getResultCode();
            LogUtils.d(TAG, "readApplicationData ret=" + ret);
            if (ret == RetCode.CLSS_RESELECT_APP) {
                reselected = true;
                ret = reselectApplication();
            }
            markTryAgainOnCommunicationError(ret);
            proceed = ret == RetCode.EMV_OK && !isContactlessTransactionFinished();
        } catch (Exception e) {
            LogUtils.e(TAG, "contactless read app data failed", e);
            finishError(errorText(e, "Contactless EMV read app data failed"));
        } finally {
            if (!proceed) {
                captureSummaryAfterCardRead();
                finishContactlessStage();
            }
        }
        if (proceed) {
            if (reselected) {
                advanceContactlessStage(firstStageAfterAppSelect());
            } else {
                advanceContactlessStage(kernel.contactless.restrictionsBeforeOfflineDataAuth()
                        ? EmvStep.PROCESS_RESTRICTIONS
                        : EmvStep.OFFLINE_DATA_AUTHENTICATION);
            }
        }
    }

    private void runContactlessCardAuth() {
        boolean proceed = false;
        boolean reselected = false;
        try {
            LogUtils.d(TAG, "============ Contactless EMV: Offline Data Authentication ============");
            tx.clsTransResult = kernel.contactless.offlineDataAuthentication();
            int ret = tx.clsTransResult.getResultCode();
            LogUtils.d(TAG, "offlineDataAuthentication ret=" + ret);
            if (ret == RetCode.CLSS_RESELECT_APP) {
                reselected = true;
                ret = reselectApplication();
            }
            markTryAgainOnCommunicationError(ret);
            proceed = ret == RetCode.EMV_OK && !isContactlessTransactionFinished();
        } catch (Exception e) {
            LogUtils.e(TAG, "contactless offline data authentication failed", e);
            finishError(errorText(e, "Contactless EMV offline data authentication failed"));
        } finally {
            if (!proceed) {
                captureSummaryAfterCardRead();
                finishContactlessStage();
            }
        }
        if (proceed) {
            if (reselected) {
                advanceContactlessStage(firstStageAfterAppSelect());
            } else if (kernel.contactless.restrictionsBeforeOfflineDataAuth()) {
                runContactlessStartTransaction();
            } else {
                advanceContactlessStage(EmvStep.PROCESS_RESTRICTIONS);
            }
        }
    }

    private void runContactlessProcessRestrictions() {
        if (!kernel.contactless.supportsGranularSteps()) {
            runContactlessStartTransaction();
            return;
        }
        boolean proceed = false;
        boolean reselected = false;
        try {
            LogUtils.d(TAG, "============ Contactless EMV: Processing Restrictions ============");
            tx.clsTransResult = kernel.contactless.processRestrictions();
            int ret = tx.clsTransResult.getResultCode();
            LogUtils.d(TAG, "processRestrictions ret=" + ret);
            if (ret == RetCode.CLSS_RESELECT_APP) {
                reselected = true;
                ret = reselectApplication();
            }
            markTryAgainOnCommunicationError(ret);
            proceed = ret == RetCode.EMV_OK && !isContactlessTransactionFinished();
        } catch (Exception e) {
            LogUtils.e(TAG, "contactless processing restrictions failed", e);
            finishError(errorText(e, "Contactless EMV processing restrictions failed"));
        } finally {
            if (!proceed) {
                captureSummaryAfterCardRead();
                finishContactlessStage();
            }
        }
        if (proceed) {
            if (reselected) {
                advanceContactlessStage(firstStageAfterAppSelect());
            } else if (kernel.contactless.restrictionsBeforeOfflineDataAuth()) {
                advanceContactlessStage(EmvStep.OFFLINE_DATA_AUTHENTICATION);
            } else {
                runContactlessStartTransaction();
            }
        }
    }

    /**
     * PROCESS_RESTRICTIONS (or OFFLINE_DATA_AUTHENTICATION) ends here: the kernel's one call does
     * the rest of the card side up to the first GENERATE AC. If the card goes online, the next
     * step is ONLINE_AUTHORIZATION; otherwise the stage ends with the card's own result.
     */
    private void runContactlessStartTransaction() {
        boolean online = false;
        try {
            LogUtils.d(TAG, "============ Contactless EMV: Start Transaction ============");
            online = startContactlessTransProcess();
            LogUtils.d(TAG, "startTransProcess result=" + tx.clsTransResult.getTransResult()
                    + ", online=" + online);
            if (!online) {
                captureTransactionSummary();
            }
        } catch (Exception e) {
            LogUtils.e(TAG, "contactless execution failed", e);
            finishError(errorText(e, "Contactless EMV failed"));
            online = false;
        } finally {
            if (!online) {
                finishContactlessStage();
            }
        }
        if (online) {
            advanceContactlessStage(EmvStep.ONLINE_AUTHORIZATION);
        }
    }

    /** Runs the kernel up to the first GENERATE AC; true when the card goes to the host. */
    private boolean startContactlessTransProcess() {
        tx.clsTransResult = kernel.contactless.startTransProcess();
        CvmResultEnum cvmResult = tx.clsTransResult.getCvmResult();
        int resultCode = tx.clsTransResult.getResultCode();
        TransResultEnum transResultEnum = tx.clsTransResult.getTransResult();
        ez("4.4", "contactless kernel (1st GENERATE AC): ret=" + resultCode
                + " result=" + transResultEnum + " cvm=" + cvmResult);
        if (resultCode != RetCode.EMV_OK) {
            markTryAgainOnCommunicationError(resultCode);
            return false;
        }
        if (transResultEnum == TransResultEnum.RESULT_CLSS_SEE_PHONE
                || transResultEnum == TransResultEnum.RESULT_TRY_AGAIN) {
            return false;
        }
        if (cvmResult == CvmResultEnum.CVM_ONLINE_PIN || cvmResult == CvmResultEnum.CVM_ONLINE_PIN_SIG) {
            int ret = onCardHolderPwd(true, pinEntry.onlineBypassEnabled(), 0, null);
            if (ret != RetCode.EMV_OK && ret != EmvConstant.ContactCallbackStatus.NO_PASSWORD) {
                engine().apduTrace().note("PICC", "online PIN not entered (" + ret + ")");
                finishError("Online PIN not entered — cancelled or timed out");
                return false;
            }
        }
        if (transResultEnum == TransResultEnum.RESULT_OFFLINE_APPROVED) {
            noteOnlineWithoutArqc(transResultEnum);
            return true;
        }
        return transResultEnum == TransResultEnum.RESULT_REQ_ONLINE;
    }

    /**
     * ONLINE_AUTHORIZATION, contactless, after the bank answered. A card that approved offline
     * (online-only terminal) ends with the host's answer. An ARQC the host did not approve ends
     * here too; an approved one goes on to ISSUER_AUTHENTICATION.
     */
    private void runContactlessOnline() {
        AuthResult answer = bankAnswer();
        if (answer != null && answer.isPinRequired()) {
            runSingleTap();
            return;
        }
        boolean issuer = false;
        try {
            OnlineResultWrapper online = PaxHostAnswer.toOnlineResult(bankAnswer());
            TransResultEnum cardResult = tx.clsTransResult.getTransResult();
            TransResultEnum hostResult = online.getTransResultEnum();
            if (cardResult == TransResultEnum.RESULT_OFFLINE_APPROVED) {
                tx.clsTransResult = hostOutcome(online, tx.clsTransResult.getCvmResult());
            } else if (hostResult != TransResultEnum.RESULT_ONLINE_APPROVED) {
                tx.clsTransResult.setTransResult(hostResult);
                tx.clsTransResult.setResultCode(hostResult.ordinal());
            } else {
                issuer = true;
            }
            if (!issuer) {
                captureTransactionSummary();
            }
        } catch (Exception e) {
            LogUtils.e(TAG, "contactless online result failed", e);
            finishError(errorText(e, "Contactless online result failed"));
            issuer = false;
        } finally {
            if (!issuer) {
                finishContactlessStage();
            }
        }
        if (issuer) {
            advanceContactlessStage(EmvStep.ISSUER_AUTHENTICATION, issuerAuthenticationDetail());
        }
    }

    /**
     * Mastercard Single Tap: the bank asks for the PIN after a tap that sent none. No second tap:
     * the PIN (CARDHOLDER_VERIFICATION, the same hook as any online PIN), then the same sale again
     * (ONLINE_AUTHORIZATION once more; PosTerminal keeps its request and id). Once only: the
     * network never asks twice (RC 90 with a PIN is a decline), and should a second "PIN
     * required" come here anyway it ends as declined — no loop.
     */
    private void runSingleTap() {
        boolean again = false;
        try {
            if (tx.singleTapPinEntered) {
                engine().apduTrace().note("EMV", "Single Tap: the PIN asked for again — declined");
                tx.clsTransResult.setTransResult(TransResultEnum.RESULT_ONLINE_DENIED);
                tx.clsTransResult.setResultCode(TransResultEnum.RESULT_ONLINE_DENIED.ordinal());
            } else {
                engine().apduTrace().note("EMV", "Single Tap: the bank asks for the PIN — no second tap");
                publish(TransactionStepEvent.of(TransactionStep.SINGLE_TAP_PIN_REQUIRED,
                        "The bank asks for the PIN"));
                int ret = onCardHolderPwd(true, false, 0, null);
                if (ret == RetCode.EMV_OK) {
                    tx.singleTapPinEntered = true;
                    again = true;
                } else {
                    engine().apduTrace().note("PICC", "Single Tap: PIN not entered (" + ret + ")");
                    finishError("Online PIN not entered — cancelled or timed out");
                }
            }
        } catch (Exception e) {
            LogUtils.e(TAG, "single tap failed", e);
            finishError(errorText(e, "Single Tap failed"));
            again = false;
        } finally {
            if (!again) {
                finishContactlessStage();
            }
        }
        if (again) {
            advanceContactlessStage(EmvStep.ONLINE_AUTHORIZATION, "Single Tap: the sale again with the PIN");
        }
    }

    /** ISSUER_AUTHENTICATION, contactless: the second tap (if the card needs it), then the end. */
    private void runContactlessIssuerAuthentication() {
        try {
            CvmResultEnum cvmResult = tx.clsTransResult.getCvmResult();
            completeContactlessIssuerAuthentication(PaxHostAnswer.toOnlineResult(bankAnswer()));
            if (cvmResult == CvmResultEnum.CVM_SIG || cvmResult == CvmResultEnum.CVM_ONLINE_PIN_SIG) {
                tx.clsTransResult.setCvmResult(CvmResultEnum.CVM_SIG);
            }
            captureTransactionSummary(true);
        } catch (Exception e) {
            LogUtils.e(TAG, "contactless issuer authentication failed", e);
            finishError(errorText(e, "Contactless issuer authentication failed"));
        } finally {
            finishContactlessStage();
        }
    }

    private void completeContactlessIssuerAuthentication(OnlineResultWrapper onlineResultWrapper) {
        IssuerRspData issuerRspData = onlineResultWrapper.getIssuerRspData();
        boolean needSecondTap = kernel.contactless.isNeedSecondTap(issuerRspData);
        ez("7.3", "contactless: host answered, second tap needed=" + needSecondTap);
        if (needSecondTap) {
            onDetect2ndTap();
            tx.clsTransResult = kernel.contactless.completeTransProcess(issuerRspData);
            if (tx.clsTransResult.getResultCode() == RetCode.EMV_OK) {
                runIssuerScriptProcessing(issuerRspData);
            }
        } else {
            tx.clsTransResult = new TransResult(RetCode.EMV_OK, TransResultEnum.RESULT_ONLINE_APPROVED, CvmResultEnum.CVM_NO_CVM);
        }
    }

    private void runIssuerScriptProcessing(IssuerRspData issuerRspData) {
        tx.pendingScripts = issuerRspData;
        goToStep(EmvStep.SCRIPT_PROCESSING, null);
        if (tx.pendingScripts != null) {
            engine().apduTrace().note("EMV",
                    "script processing step did not run — running the scripts anyway");
            processIssuerScripts();
        }
    }

    private void processIssuerScripts() {
        IssuerRspData issuerRspData = tx.pendingScripts;
        tx.pendingScripts = null;
        tx.clsTransResult = kernel.contactless.issuerScriptProcessing(issuerRspData);
    }

    private void noteOnlineWithoutArqc(TransResultEnum cardResult) {
        LogUtils.i(TAG, "Going online without an ARQC (kernel approved offline, card result "
                + cardResult + ")");
        engine().apduTrace().note("EMV", "kernel approved offline — card result " + cardResult
                + ", sending to the host (online-only terminal)");
    }

    private static TransResult hostOutcome(OnlineResultWrapper online, CvmResultEnum cvmResult) {
        TransResultEnum outcome = online.getTransResultEnum();
        int code = outcome == TransResultEnum.RESULT_ONLINE_APPROVED ? RetCode.EMV_OK
                : outcome.ordinal();
        return new TransResult(code, outcome, cvmResult != null ? cvmResult : CvmResultEnum.CVM_NO_CVM);
    }

    private void markTryAgainOnCommunicationError(int ret) {
        boolean communicationError = ret == RetCode.ICC_CMD_ERR || ret == RetCode.ICC_RESET_ERR
                || ret == RetCode.CLSS_TRY_AGAIN;
        if (!communicationError) {
            return;
        }
        LogUtils.w(TAG, "Contactless communication error ret=" + ret + " — asking to tap again");
        engine().apduTrace().note("PICC",
                "card communication error " + ret + " — tap again");
        tx.clsTransResult = new TransResult(ret, TransResultEnum.RESULT_TRY_AGAIN,
                CvmResultEnum.CVM_NO_CVM);
    }

    private boolean isContactlessTransactionFinished() {
        return tx.clsTransResult != null && tx.clsTransResult.getTransResult() != null;
    }

    private void finishContactlessStage() {
        kernel.contactless.unregisterClssProcessListener();
        PaxReaders.close(true);
        if (!isRunning()) {
            noteResultNotReported();
            return;
        }
        try {
            checkContactlessResult();
        } catch (Exception e) {
            LogUtils.e(TAG, "checkClsResult error", e);
            finishError(errorText(e, "checkClsResult failed"));
        }
    }

    /** The transaction was cancelled or has already ended (an error): it ends only once. */
    private void noteResultNotReported() {
        String why = isCancelled() ? "cancelled" : "the transaction has already ended";
        LogUtils.i(TAG, why + " — the card's result is not reported");
        engine().apduTrace().note("EMV", why + " — the card's result is not reported");
    }

    private void advanceContactlessStage(EmvStep next) {
        advanceContactlessStage(next, null);
    }

    private void advanceContactlessStage(EmvStep next, @Nullable String detail) {
        if (!goToStep(next, detail)) {
            finishContactlessStage();
        }
    }

    private void checkContactlessResult() {
        if (tx.clsTransResult == null) {
            LogUtils.e(TAG, "check result: no clsTransResult recorded — treating as offline denied");
            offlineDenied(-1);
            return;
        }
        int resultCode = tx.clsTransResult.getResultCode();
        TransResultEnum transResultEnum = tx.clsTransResult.getTransResult();
        CvmResultEnum cvmResult = tx.clsTransResult.getCvmResult();
        LogUtils.d(TAG, "result code: " + resultCode
                + ", trans result: " + transResultEnum
                + ", cvm result: " + cvmResult);
        ez("7.3", "contactless outcome: ret=" + resultCode + " result=" + transResultEnum
                + " cvm=" + cvmResult);
        if (transResultEnum == TransResultEnum.RESULT_CLSS_SEE_PHONE) {
            clsLastNeedSeePhone = true;
            seePhone();
            return;
        }
        if (transResultEnum == TransResultEnum.RESULT_TRY_AGAIN) {
            tryAgain();
            return;
        }
        if (resultCode == RetCode.EMV_OK) {
            if (cvmResult == CvmResultEnum.CVM_CONSUMER_DEVICE) {
                LogUtils.d(TAG, "CDCVM performed on the consumer device");
            }
            if (transResultEnum == TransResultEnum.RESULT_OFFLINE_APPROVED) {
                offlineApproved();
            } else if (transResultEnum == TransResultEnum.RESULT_ONLINE_APPROVED) {
                completeApproved("RESULT_ONLINE_APPROVED");
            } else {
                offlineDenied(RetCode.CLSS_DECLINE);
            }
        } else {
            if (transResultEnum == TransResultEnum.RESULT_CLSS_TRY_ANOTHER_INTERFACE
                    || resultCode == RetCode.CLSS_USE_CONTACT) {
                tryAnotherInterface();
            } else if (transResultEnum == TransResultEnum.RESULT_ONLINE_DENIED) {
                completeDeclined("Online Denied");
            } else if (transResultEnum == TransResultEnum.RESULT_ONLINE_FAILED) {
                onlineFailed();
            } else if (transResultEnum == TransResultEnum.RESULT_ONLINE_CARD_DENIED) {
                completeDeclined("Online Card Denied code=" + resultCode);
            } else {
                offlineDenied(resultCode);
            }
        }
    }

    private String getContactlessPan() {
        if (tx.clsCachedTrack2Data != null && !tx.clsCachedTrack2Data.isEmpty()) {
            return TrackUtils.getPan(tx.clsCachedTrack2Data);
        }
        String track2Data = getContactlessTrack2Data();
        if (track2Data != null && !track2Data.isEmpty()) {
            return TrackUtils.getPan(track2Data);
        }
        return PaxCardData.panFromTag(kernel.contactless.getTlv(TagsTable.PAN));
    }

    private String getContactlessTrack2Data() {
        tx.clsCachedTrack2Data = TrackUtils.getTrack2FromTag57(kernel.contactless.getTlv(TagsTable.TRACK2));
        return tx.clsCachedTrack2Data;
    }

    private String getContactlessCardholderName() {
        return PaxCardData.asciiText(kernel.contactless.getTlv(TagsTable.CARDHOLDER_NAME));
    }

    private void runContactAppSelect() {
        boolean proceed = false;
        try {
            DeviceManager.getInstance().setIDevice(EmvDeviceImpl.getInstance());
            LogUtils.d(TAG, "============ Contact EMV: App Select ============");
            tx.cachedTrack2Data = null;
            resetTransactionSummary();
            kernel.contact.registerEmvProcessListener(this);
            tx.transResult = selectApplicationWithRetry();
            int ret = tx.transResult.getResultCode();
            LogUtils.d(TAG, "selectApplication ret=" + ret);
            proceed = ret == RetCode.EMV_OK && !isContactTransactionFinished();
        } catch (Exception e) {
            LogUtils.e(TAG, "contact app select failed", e);
            finishError(errorText(e, "Contact EMV app select failed"));
        } finally {
            if (!proceed) {
                finishContactStage();
            }
        }
        if (proceed) {
            advanceContactStage(EmvStep.READ_APPLICATION_DATA);
        }
    }

    private TransResult selectApplicationWithRetry() {
        TransResult result = kernel.contact.selectApplication();
        for (int attempt = 1; result.getResultCode() != RetCode.EMV_OK
                && attempt < ICC_APP_SELECT_MAX_ATTEMPTS && !isCancelled(); attempt++) {
            LogUtils.w(TAG, "selectApplication ret=" + result.getResultCode() + " (attempt "
                    + attempt + "/" + ICC_APP_SELECT_MAX_ATTEMPTS
                    + ") — power-cycling ICC and retrying");
            try {
                EmvFlowRuntime.getDal().getIcc().close((byte) 0);
            } catch (Exception ignored) {
            }
            try {
                Thread.sleep(ICC_POWER_SETTLE_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            result = kernel.contact.selectApplication();
        }
        return result;
    }

    private void runContactReadAppData() {
        boolean proceed = false;
        try {
            LogUtils.d(TAG, "============ Contact EMV: Read App Data ============");
            tx.transResult = kernel.contact.readApplicationData();
            int ret = tx.transResult.getResultCode();
            LogUtils.d(TAG, "readApplicationData ret=" + ret);
            proceed = ret == RetCode.EMV_OK && !isContactTransactionFinished();
        } catch (Exception e) {
            LogUtils.e(TAG, "contact read app data failed", e);
            finishError(errorText(e, "Contact EMV read app data failed"));
        } finally {
            if (!proceed) {
                finishContactStage();
            }
        }
        if (proceed) {
            advanceContactStage(EmvStep.SET_TRANSACTION_DATA);
        }
    }

    private void runContactSetTransactionData() {
        boolean proceed = false;
        try {
            LogUtils.d(TAG, "============ Contact EMV: Set Transaction Data ============");
            tx.transResult = kernel.contact.setTransactionData();
            int ret = tx.transResult.getResultCode();
            LogUtils.d(TAG, "setTransactionData ret=" + ret);
            proceed = ret == RetCode.EMV_OK && !isContactTransactionFinished();
        } catch (Exception e) {
            LogUtils.e(TAG, "contact set transaction data failed", e);
            finishError(errorText(e, "Contact EMV set transaction data failed"));
        } finally {
            if (!proceed) {
                finishContactStage();
            }
        }
        if (proceed) {
            advanceContactStage(EmvStep.OFFLINE_DATA_AUTHENTICATION);
        }
    }

    private void runContactCardAuth() {
        boolean proceed = false;
        try {
            LogUtils.d(TAG, "============ Contact EMV: Card Auth ============");
            tx.transResult = kernel.contact.cardAuthentication();
            int ret = tx.transResult.getResultCode();
            LogUtils.d(TAG, "cardAuthentication ret=" + ret);
            proceed = ret == RetCode.EMV_OK && !isContactTransactionFinished();
        } catch (Exception e) {
            LogUtils.e(TAG, "contact card auth failed", e);
            finishError(errorText(e, "Contact EMV card auth failed"));
        } finally {
            if (!proceed) {
                finishContactStage();
            }
        }
        if (proceed) {
            advanceContactStage(EmvStep.PROCESS_RESTRICTIONS);
        }
    }

    private void advanceContactStage(EmvStep next) {
        advanceContactStage(next, null);
    }

    private void advanceContactStage(EmvStep next, @Nullable String detail) {
        if (!goToStep(next, detail)) {
            finishContactStage();
        }
    }

    /**
     * PROCESS_RESTRICTIONS ends here: the kernel's one call does restrictions, CVM, risk
     * management, action analysis and the first GENERATE AC. If the card goes online, the next
     * step is ONLINE_AUTHORIZATION; otherwise the stage ends with the card's own result.
     */
    private void runContactStartTransaction() {
        boolean online = false;
        try {
            LogUtils.d(TAG, "============ Contact EMV: Start Transaction ============");
            online = startContactTransProcess();
            LogUtils.d(TAG, "startTransProcess result=" + tx.transResult.getTransResult()
                    + ", online=" + online);
            if (!online) {
                captureTransactionSummary();
            }
        } catch (Exception e) {
            LogUtils.e(TAG, "contact execution failed", e);
            finishError(errorText(e, "Contact EMV failed"));
            online = false;
        } finally {
            if (!online) {
                finishContactStage();
            }
        }
        if (online) {
            advanceContactStage(EmvStep.ONLINE_AUTHORIZATION);
        }
    }

    /** Runs the kernel up to the first GENERATE AC; true when the card goes to the host. */
    private boolean startContactTransProcess() {
        tx.transResult = kernel.contact.startTransProcess();
        int resultCode = tx.transResult.getResultCode();
        TransResultEnum transResultEnum = tx.transResult.getTransResult();
        ez("4.4", "chip kernel (1st GENERATE AC): ret=" + resultCode
                + " result=" + transResultEnum + " cvm=" + tx.transResult.getCvmResult());
        if (resultCode != RetCode.EMV_OK) {
            return false;
        }
        if (transResultEnum == TransResultEnum.RESULT_OFFLINE_APPROVED) {
            noteOnlineWithoutArqc(transResultEnum);
            return true;
        }
        return transResultEnum == TransResultEnum.RESULT_REQ_ONLINE;
    }

    /**
     * ONLINE_AUTHORIZATION, contact, after the bank answered. A card that approved offline
     * (online-only terminal) ends with the host's answer. An ARQC always goes on to
     * ISSUER_AUTHENTICATION, whatever the host said: the card must give its second GENERATE AC.
     */
    private void runContactOnline() {
        boolean issuer = false;
        try {
            OnlineResultWrapper online = PaxHostAnswer.toOnlineResult(bankAnswer());
            if (tx.transResult.getTransResult() == TransResultEnum.RESULT_OFFLINE_APPROVED) {
                tx.transResult = hostOutcome(online, tx.transResult.getCvmResult());
                captureTransactionSummary();
            } else {
                tx.transResult.setResultCode(online.getResultCode());
                tx.transResult.setTransResult(online.getTransResultEnum());
                issuer = true;
            }
        } catch (Exception e) {
            LogUtils.e(TAG, "contact online result failed", e);
            finishError(errorText(e, "Contact online result failed"));
            issuer = false;
        } finally {
            if (!issuer) {
                finishContactStage();
            }
        }
        if (issuer) {
            advanceContactStage(EmvStep.ISSUER_AUTHENTICATION, issuerAuthenticationDetail());
        }
    }

    /** ISSUER_AUTHENTICATION, contact: ARPC, scripts and the second GENERATE AC, then the end. */
    private void runContactIssuerAuthentication() {
        try {
            completeContactIssuerAuthentication(PaxHostAnswer.toOnlineResult(bankAnswer()));
            captureTransactionSummary(true);
        } catch (Exception e) {
            LogUtils.e(TAG, "contact issuer authentication failed", e);
            finishError(errorText(e, "Contact issuer authentication failed"));
        } finally {
            finishContactStage();
        }
    }

    private void completeContactIssuerAuthentication(OnlineResultWrapper onlineResultWrapper) {
        IssuerRspData issuerRspData = onlineResultWrapper.getIssuerRspData();
        int onlineResultCode = onlineResultWrapper.getResultCode();
        Log.d(TAG, "startContactTransProcess: "+issuerRspData);
        ez("7.3", "chip: host answer to the card: online result=" + onlineResultCode
                + " (" + EOnlineResult.APPROVE.getResultCode() + "=approve, "
                + EOnlineResult.FAILED.getResultCode() + "=failed)");
        TransResult secondTransResult = kernel.contact.completeTransProcess(issuerRspData);
        ez("7.3", "chip kernel (2nd GENERATE AC): ret=" + secondTransResult.getResultCode()
                + " result=" + secondTransResult.getTransResult());

        tx.transResult.setResultCode(secondTransResult.getResultCode());
        if (onlineResultCode == EOnlineResult.APPROVE.getResultCode()) {
            tx.transResult.setTransResult(secondTransResult.getTransResult() != TransResultEnum.RESULT_ONLINE_APPROVED
                    ? TransResultEnum.RESULT_ONLINE_CARD_DENIED : TransResultEnum.RESULT_ONLINE_APPROVED);
        } else if (onlineResultCode == EOnlineResult.FAILED.getResultCode()) {
            tx.transResult.setTransResult(secondTransResult.getTransResult() != TransResultEnum.RESULT_ONLINE_APPROVED
                    ? TransResultEnum.RESULT_ONLINE_FAILED : TransResultEnum.RESULT_ONLINE_FAILED_CARD_APPROVED);
        } else {
            tx.transResult.setTransResult(TransResultEnum.RESULT_ONLINE_DENIED);
        }
    }

    private boolean isContactTransactionFinished() {
        return tx.transResult != null && tx.transResult.getTransResult() != null;
    }

    private void finishContactStage() {
        kernel.contact.registerEmvProcessListener(null);
        PaxReaders.close(false);
        if (tx.activePinPad != null) {
            tx.activePinPad.dismiss();
            tx.activePinPad = null;
        }
        if (!isRunning()) {
            noteResultNotReported();
            return;
        }
        try {
            checkContactResult();
        } catch (Exception e) {
            LogUtils.e(TAG, "checkContactResult error", e);
            finishError(errorText(e, "checkContactResult failed"));
        }
    }

    private void checkContactResult() {
        if (tx.transResult == null) {
            LogUtils.e(TAG, "check result: no transResult recorded — treating as offline denied");
            offlineDenied(-1);
            return;
        }
        int resultCode = tx.transResult.getResultCode();
        TransResultEnum transResultEnum = tx.transResult.getTransResult();
        if (transResultEnum == null) {
            LogUtils.e(TAG, "check result: no terminal result recorded, code = " + resultCode
                    + " — treating as offline denied");
            offlineDenied(resultCode);
            return;
        }
        CvmResultEnum cvmResult = tx.transResult.getCvmResult();
        if (cvmResult == null) {
            cvmResult = CvmResultEnum.CVM_NO_CVM;
        }
        LogUtils.d(TAG, "check result: code = " + resultCode
                + ", enum = " + transResultEnum.name()
                + ", cvm = " + cvmResult.name());
        ez("7.3", "chip outcome: ret=" + resultCode + " result=" + transResultEnum.name()
                + " cvm=" + cvmResult.name());
        switch (transResultEnum) {
            case RESULT_OFFLINE_APPROVED:
                offlineApproved();
                break;
            case RESULT_ONLINE_APPROVED:
                completeApproved("RESULT_ONLINE_APPROVED");
                break;
            case RESULT_ONLINE_CARD_DENIED:
                completeDeclined("Online Card Denied code=" + resultCode);
                break;
            case RESULT_ONLINE_FAILED_CARD_APPROVED:
            case RESULT_ONLINE_FAILED:
                onlineFailed();
                break;
            case RESULT_ONLINE_DENIED:
                completeDeclined("Online Denied");
                break;
            case RESULT_OFFLINE_DENIED:
                offlineDenied(resultCode);
                break;
            case RESULT_FALLBACK:
                fallback();
                break;
            default:
                LogUtils.e(TAG, "Cannot handle this statement");
                offlineDenied(resultCode);
                break;
        }
    }

    private String getContactPan() {
        if (tx.cachedTrack2Data != null && !tx.cachedTrack2Data.isEmpty()) {
            return TrackUtils.getPan(tx.cachedTrack2Data);
        }
        String track2Data = getContactTrack2Data();
        if (track2Data != null && !track2Data.isEmpty()) {
            return TrackUtils.getPan(track2Data);
        }
        return PaxCardData.panFromTag(kernel.contact.getTlv(TagsTable.PAN));
    }

    private String getContactTrack2Data() {
        tx.cachedTrack2Data = TrackUtils.getTrack2FromTag57(kernel.contact.getTlv(TagsTable.TRACK2));
        return tx.cachedTrack2Data;
    }

    private String getContactCardholderName() {
        return PaxCardData.asciiText(kernel.contact.getTlv(TagsTable.CARDHOLDER_NAME));
    }

    private boolean prepareKernel(@NonNull TransactionConfig config) {
        if (!config.allowsChip() && !config.allowsContactless()) {
            return true;
        }
        try {
            EmvFlowRuntime.init(EmvFlowRuntime.getApp());
        } catch (Throwable t) {
            LogUtils.e(TAG, "EmvFlowRuntime.init failed", t);
        }
        if (!EmvFlowRuntime.isReady()) {
            LogUtils.e(TAG, "Neptune DAL is not ready — cannot start EMV");
            EasyLog.w("3.1", "PAX", "Neptune DAL is not ready — cannot start EMV");
            return false;
        }

        initializeTerminalIfNeeded();

        PaxReaders.close(true);

        byte requested = 0;
        if (config.allowsChip()) {
            requested |= SearchMode.INSERT;
        }
        if (config.allowsContactless()) {
            requested |= SearchMode.INTERNAL_WAVE;
        }
        try {
            kernel.contact = new ContactProcess();
            long setUpStart = SystemClock.elapsedRealtime();
            byte adjusted = runPreTransProcess(config, requested);
            engine().apduTrace().note("EMV", "kernel set-up for this transaction: "
                    + (SystemClock.elapsedRealtime() - setUpStart) + " ms");
            kernel.contactReady = SearchMode.isSupportIcc(adjusted);
            kernel.contactlessReady = SearchMode.isWave(adjusted);
            ez("3.1", "kernel prepared in " + (SystemClock.elapsedRealtime() - setUpStart)
                    + " ms: type=" + config.getType() + " procCode=" + config.getProcCode()
                    + " amount=" + config.getAmountMinor()
                    + " currency=" + CurrencyConverter.getCurrencyCode()
                    + " asked chip=" + config.allowsChip()
                    + " contactless=" + config.allowsContactless()
                    + " -> chip ready=" + kernel.contactReady
                    + " contactless ready=" + kernel.contactlessReady
                    + " magstripe=" + config.isMagstripe()
                    + " fallback=" + tx.fallbackAttempt);
            if (config.allowsContactless() && !kernel.contactlessReady) {
                engine().apduTrace().note("PICC",
                        "contactless disabled for this transaction: pre-processing failed");
            }
            if (adjusted == 0) {
                LogUtils.e(TAG, "preTransProcess disabled every search mode");
                return false;
            }
            return true;
        } catch (Exception e) {
            LogUtils.e(TAG, "preTransProcess failed", e);
            EasyLog.e("3.1", "PAX", "kernel pre-processing failed", e);
            return false;
        }
    }

    private void initializeTerminalIfNeeded() {
        if (EmvParamService.isLoaded()) {
            return;
        }
        long start = SystemClock.elapsedRealtime();
        kernel.params.getCachedEmvParam();
        ez("3.1", "EMV parameters loaded from the database in "
                + (SystemClock.elapsedRealtime() - start) + " ms");
        engine().apduTrace().note("EMV", "terminal initialization (EMV parameters loaded"
                + " from the database): " + (SystemClock.elapsedRealtime() - start) + " ms");
    }

    private static final long AMOUNT_OTHER_MINOR = 0L;

    private static final long TRANSACTION_SEQUENCE_COUNTER = 0L;

    private static byte[] amountOtherBcd() {
        return ConvertUtils.strToBcdPaddingLeft(String.format(Locale.US, "%012d", AMOUNT_OTHER_MINOR));
    }

    private byte runPreTransProcess(@NonNull TransactionConfig config, byte searchCardMode) {
        DeviceManager.getInstance().setIDevice(EmvDeviceImpl.getInstance());
        byte[] proc = ConvertHelper.getConvert().strToBcdPaddingRight(config.getProcCode());
        EmvProcessParam cachedEmvParam = kernel.params.getCachedEmvParam();
        String dateTime = timestamp();
        EmvTransParam transParam = new EmvTransParam.Builder()
                .setTransType(proc[0])
                .setAmount(config.getAmountMinor())
                .setAmountOther(AMOUNT_OTHER_MINOR)
                .setTerminalID(cachedEmvParam.getTermConfig().getTerminalId())
                .setTransCurrencyCode(CurrencyConverter.getCurrencyCode())
                .setTransCurrencyExponent((byte) CurrencyConverter.getDigitsNum())
                .setTransDate(ConvertUtils.strToBcdPaddingLeft(dateTime.substring(2, 8)))
                .setTransTime(ConvertUtils.strToBcdPaddingLeft(dateTime.substring(8)))
                .setTransTraceNo(TRANSACTION_SEQUENCE_COUNTER)
                .setFlowType(EmvTransParam.FLOWTYPE_COMPLETE)
                .setMaskPattern("")
                .setPciMode((byte) 1)
                .setPinLenSet(pinEntry.offlinePinLengths().getBytes(StandardCharsets.US_ASCII))
                .setPciTimeout(60 * 1000)
                .create();
        transTime = transParam.getTransTime();
        EmvProcessParam.Builder processParamBuilder = new EmvProcessParam.Builder()
                .setTermConfig(cachedEmvParam.getTermConfig())
                .setCapkParam(cachedEmvParam.getCapkParam())
                .setEmvTransParam(transParam);

        if (SearchMode.isSupportIcc(searchCardMode)) {
            processParamBuilder.setEmvAidList(cachedEmvParam.getEmvAidList());
            int contactRet = kernel.contact.preTransProcess(processParamBuilder.create());
            if (contactRet != RetCode.EMV_OK) {
                LogUtils.e(TAG, "contact pre process failed, ret=" + contactRet);
                EasyLog.w("3.1", "PAX", "contact pre-processing failed, ret=" + contactRet
                        + " — chip not offered");
                searchCardMode = (byte) (searchCardMode & (~SearchMode.INSERT));
            }
        }
        if (SearchMode.isSupportInternalPicc(searchCardMode)
                || SearchMode.isSupportExternalPicc(searchCardMode)) {
            processParamBuilder.setAmexParam(cachedEmvParam.getAmexParam())
                    .setPassParam(cachedEmvParam.getPayPassParam())
                    .setPayWaveParam(cachedEmvParam.getPayWaveParam())
                    .setDpasParam(cachedEmvParam.getDpasParam())
                    .setEFTParam(cachedEmvParam.getEftParam())
                    .setJcbParam(cachedEmvParam.getJcbParam())
                    .setMirParam(cachedEmvParam.getMirParam())
                    .setPbocParam(cachedEmvParam.getPbocParam())
                    .setPureParam(cachedEmvParam.getPureParam())
                    .setRuPayParam(cachedEmvParam.getRuPayParam());
            int contactlessRet = kernel.contactless.preTransProcess(processParamBuilder.create());
            if (contactlessRet != RetCode.EMV_OK) {
                LogUtils.e(TAG, "contactless pre process failed, ret=" + contactlessRet
                        + " — contactless won't be offered for this transaction");
                EasyLog.w("3.1", "PAX", "contactless pre-processing failed, ret="
                        + contactlessRet + " — contactless not offered");
                searchCardMode = (byte) (searchCardMode & (~SearchMode.WAVE));
            }
        }
        return searchCardMode;
    }

    /**
     * The kernel calls this as soon as it has read the card (GPO + records), before it decides
     * the outcome. So this is where the card is "read": the card data is there, and nothing the
     * card decides has happened yet. A kernel without granular steps does set-data and read in
     * one call, so both steps are announced here, in their EMV order.
     */
    @Override
    public void onReadCardOk() {
        if (!kernel.contactless.supportsGranularSteps()) {
            goToStep(EmvStep.SET_TRANSACTION_DATA, null);
            goToStep(EmvStep.READ_APPLICATION_DATA, null);
        }
        publish(TransactionStepEvent.of(TransactionStep.APPLICATION_SELECTED, "contactless"));
        kernel.contactless.setTlv(TagsTable.TERMINAL_ID,
                kernel.params.getCachedEmvParam().getTermConfig().getTerminalId());
        publish(TransactionStepEvent.builder(TransactionStep.CARD_READ)
                .put(TransactionStepEvent.KEY_PAN, safe(getContactlessPan()))
                .put(TransactionStepEvent.KEY_ISSUER_NAME, "PAX Issuer")
                .put(TransactionStepEvent.KEY_CARDHOLDER_NAME, safe(getContactlessCardholderName()))
                .put(TransactionStepEvent.KEY_MODE, "Contactless")
                .build());
    }

    /**
     * Part of PAX's callback interface, but the PAX kernel never calls it. The card work it
     * used to do (step announcements, terminal ID, CARD_READ) is in {@link #onReadCardOk()}.
     */
    @Override
    public int confirmCard() {
        return EmvConstant.ContactCallbackStatus.CONTACT_OK;
    }

    @Override
    public int onWaitAppSelect(boolean isFirstSelect, List<CandidateAID> candList) {
        tx.candidates = candList;
        int candidates = candList == null ? 0 : candList.size();
        return ask(isFirstSelect
                        ? EmvStep.WAIT_APPLICATION_SELECTION
                        : EmvStep.FINAL_APPLICATION_SELECTION,
                candidates + " candidate AID(s)"
                        + (showsAppSelectDialog(candList) ? "" : ", selecting first"),
                EmvConstant.ContactCallbackStatus.USER_CANCEL);
    }

    @Override
    public int showConfirmCard() {
        publish(TransactionStepEvent.builder(TransactionStep.CARD_READ)
                .put(TransactionStepEvent.KEY_PAN, safe(getContactPan()))
                .put(TransactionStepEvent.KEY_ISSUER_NAME, "PAX Issuer")
                .put(TransactionStepEvent.KEY_CARDHOLDER_NAME, safe(getContactCardholderName()))
                .put(TransactionStepEvent.KEY_MODE, "Contact")
                .build());
        return EmvConstant.ContactCallbackStatus.CONTACT_OK;
    }

    @Override
    public int onCardHolderPwd(boolean isOnlinePin, boolean supportPINByPass, int leftTimes,
            byte[] pinData) {
        tx.pinRequest = new PinRequest(isOnlinePin, supportPINByPass, leftTimes);
        return ask(isOnlinePin ? EmvStep.CARDHOLDER_VERIFICATION : EmvStep.OFFLINE_PIN_VERIFICATION,
                isOnlinePin ? "online PIN" : null,
                EmvConstant.ContactCallbackStatus.USER_CANCEL);
    }

    private int enterPin(PinRequest request, long amountMinor) {
        publish(TransactionStepEvent.builder(TransactionStep.CARDHOLDER_VERIFIED)
                .put(TransactionStepEvent.KEY_ONLINE_PIN, request.online)
                .put(TransactionStepEvent.KEY_PIN_BYPASS, pinEntry.bypassAllowed(request))
                .put(TransactionStepEvent.KEY_PIN_TRIES_LEFT, request.leftTimes)
                .build());
        Byte pinKeyIndex = activeConfig != null ? activeConfig.getPinKeyIndex() : null;
        boolean useAes = activeConfig == null || activeConfig.isUseAesPinBlock();
        ez("4.3", "PIN pad: " + (request.online ? "online" : "offline") + " PIN"
                + " bypass=" + pinEntry.bypassAllowed(request)
                + " triesLeft=" + request.leftTimes
                + " keyIndex=" + pinKeyIndex + " aes=" + useAes);
        long shownAt = SystemClock.elapsedRealtime();
        int ret = pinEntry.enter(request,amountMinor, tx, () -> {
            if (activeCard == null) {
                return tx.singleTapPan != null ? tx.singleTapPan : "";
            }
            return activeCard.isContactless() ? getContactlessPan() : getContactPan();
        }, pinKeyIndex, useAes);
        ez("4.3", "PIN pad closed after " + (SystemClock.elapsedRealtime() - shownAt) + " ms: ret="
                + ret + (ret == RetCode.EMV_OK ? " (entered)"
                        : ret == EmvConstant.ContactCallbackStatus.NO_PASSWORD ? " (bypassed)"
                        : " (cancelled / timeout / error)")
                + (request.online ? " pinBlock=" + (tx.lastOnlinePinBlock != null ? "yes" : "no") : ""));
        return ret;
    }

    /**
     * Part of PAX's callback interface, but the PAX kernel never calls it. Going online is the
     * ONLINE_AUTHORIZATION step ({@link #onOnlineAuthorization}); this only gives the bank's
     * answer in PAX's shape if anything ever asks.
     */
    @NonNull
    @Override
    public OnlineResultWrapper startOnlineProcess() {
        return PaxHostAnswer.toOnlineResult(bankAnswer());
    }

    private String issuerAuthenticationDetail() {
        AuthResult auth = bankAnswer();
        if (auth == null) {
            return "online failed: no host response";
        }
        return auth.isApproved() ? "host approved"
                : auth.isFailed() ? "online failed: " + auth.getMessage() : "host declined";
    }

    @Override
    protected Field55 field55() {
        return Field55.read(this::readIccTag,
                activeConfig != null ? activeConfig.getTagList() : null);
    }

    private byte[] readIccTag(int tag) {
        byte[] value = readKernelTlv(tag);
        if (value != null && value.length > 0) {
            return value;
        }
        if (tag == TagsTable.AMOUNT_OTHER) {
            return amountOtherBcd();
        }
        byte[] fromTerminal = PaxTerminalTags.resolve(tag, terminalTagContext());
        if (fromTerminal != null) {
            LogUtils.d(TAG, "Field 55: " + Integer.toHexString(tag).toUpperCase(Locale.US)
                    + " not in the kernel — using terminal config value "
                    + ConvertUtils.bcd2Str(fromTerminal));
            return fromTerminal;
        }
        return value;
    }

    private PaxTerminalTags.Context terminalTagContext() {
        boolean contactless = activeCard != null && activeCard.isContactless();
        TransResult result = contactless ? tx.clsTransResult : tx.transResult;
        byte[] selectedAid = readKernelTlv(TAG_SELECTED_AID);
        String serial;
        try {
            serial = ModelInfo.getInstance().getSN();
        } catch (RuntimeException e) {
            LogUtils.w(TAG, "Field 55: terminal serial unavailable for 9F1E: " + e.getMessage());
            serial = null;
        }
        return new PaxTerminalTags.Context(
                kernel.params.getCachedEmvParam(),
                selectedAid != null && selectedAid.length > 0 ? selectedAid : null,
                contactless,
                result != null ? result.getCvmResult() : null,
                transTime,
                serial);
    }

    @Override
    protected TransactionConfig addOnlineRequestData(TransactionConfig config) {
        if (activeCard == null) {
            return config;
        }
        if (activeCard.isNonEmv()) {
            String track1 = activeCard.getTrack1();
            String track2 = activeCard.getTrack2();
            String track3 = activeCard.getTrack3();
            String pan = activeCard.isManual()
                    ? (activeCard.getManualPan() != null ? activeCard.getManualPan() : "")
                    : PaxCardData.panFromTrack2(track2 != null ? track2 : "");
            String expDate = PaxCardData.expDateFromTrack2(track2);
            String holder = PaxCardData.cardholderFromTrack1(track1);
            EmvTransactionResult nonEmv = new EmvTransactionResult.Builder()
                    .pan(pan)
                    .maskedPan(PaxCardData.maskPan(pan))
                    .track1(track1)
                    .track2(track2)
                    .track3(track3)
                    .expDate(expDate)
                    .cardHolderName(holder)
                    .issuerName(activeCard.isManual() ? "MANUAL" : "MAG")
                    .hasPin(false)
                    .pinEnterMode(PinEnterMode.NO_CVM)
                    .fallback(tx.fallbackAttempt)
                    .emvResult(EmvTransResult.EMV_ONLINE_REQUEST)
                    .entryMethod(activeCard.getEntryMethod())
                    .build();
            return config.withPan(pan).withEmvResult(nonEmv);
        }
        boolean contactless = activeCard.isContactless();
        String pan = contactless ? getContactlessPan() : getContactPan();
        if (contactless) {
            lastTap.cardRead(pan);
        }
        String track2 = contactless ? getContactlessTrack2Data() : getContactTrack2Data();
        String cardHolderName = contactless ? getContactlessCardholderName() : getContactCardholderName();
        String onlinePinBlockHex = tx.lastOnlinePinBlock != null
                ? ConvertUtils.bcd2Str(tx.lastOnlinePinBlock, tx.lastOnlinePinBlock.length)
                : null;
        return config.withPan(pan)
                .withOnlinePinBlock(onlinePinBlockHex)
                .withEmvResult(buildEmvTransactionResult(pan, track2, cardHolderName,
                        config.getIccData(), onlinePinBlockHex, contactless));
    }

    private EmvTransactionResult buildEmvTransactionResult(@Nullable String pan, @Nullable String track2,
            @Nullable String cardHolderName, @Nullable String chipData,
            @Nullable String onlinePinBlockHex, boolean contactless) {
        TransResult currentResult = contactless ? tx.clsTransResult : tx.transResult;
        CvmResultEnum cvmResult = currentResult != null && currentResult.getCvmResult() != null
                ? currentResult.getCvmResult() : CvmResultEnum.CVM_NO_CVM;
        boolean hasPin = onlinePinBlockHex != null
                || cvmResult == CvmResultEnum.CVM_OFFLINE_PIN;
        PinEnterMode pinEnterMode = toPinEnterMode(cvmResult, onlinePinBlockHex);
        EmvTransResult outcome = toEmvTransResult(
                currentResult != null ? currentResult.getTransResult() : null);

        String cid = readKernelTlvHex(TagsTable.CRYPTO);
        int cidValue = cid != null && !cid.isEmpty() ? Integer.parseInt(cid, 16) : -1;
        boolean isArqc = (cidValue & 0xC0) == 0x80;
        boolean isTc = (cidValue & 0xC0) == 0x40;
        String cryptogram = readKernelTlvHex(TagsTable.APP_CRYPTO);

        String expDateRaw = readKernelTlvHex(TagsTable.EXPIRE_DATE);
        String expDate = expDateRaw != null && expDateRaw.length() >= 4 ? expDateRaw.substring(0, 4) : null;
        if (expDate == null) {
            // Visa qVSDC (and other contactless cards) may not return 5F24: the expiry is then
            // only in Track 2 Equivalent Data (57), PAN D YYMM ...
            expDate = PaxCardData.expDateFromTrack2(track2);
            if (expDate != null) {
                LogUtils.d(TAG, "5F24 not in the kernel — expiry date taken from Track 2: " + expDate);
            }
        }

        String emvAppLabel = readKernelAsciiTlv(TagsTable.APP_LABEL);
        String emvAppName = readKernelAsciiTlv(TagsTable.APP_NAME);
        String issuerName = emvAppName != null ? emvAppName : emvAppLabel;
        Field55 f55 = lastField55();

        return new EmvTransactionResult.Builder()
                .pan(pan)
                .maskedPan(PaxCardData.maskPan(pan))
                .track2(track2)
                .expDate(expDate)
                .cardHolderName(cardHolderName)
                .cardSerialNo(readKernelTlvHex(TagsTable.PAN_SEQ_NO))
                .chipData(chipData)
                .pinBlock(onlinePinBlockHex)
                .emvAppLabel(emvAppLabel)
                .emvAppName(emvAppName)
                .aid(readKernelTlvHex(TAG_SELECTED_AID))
                .tvr(readKernelTlvHex(TagsTable.TVR))
                .tsi(readKernelTlvHex(TagsTable.TSI))
                .atc(readKernelTlvHex(TagsTable.ATC))
                .arqc(isArqc ? cryptogram : null)
                .tc(isTc ? cryptogram : null)
                .issuerName(issuerName)
                .hasPin(hasPin)
                .pinEnterMode(pinEnterMode)
                .fallback(tx.fallbackAttempt)
                .emvResult(outcome)
                .entryMethod(contactless ? EntryMethod.CONTACTLESS : EntryMethod.CHIP)
                .tagValues(f55 != null ? f55.tagValues() : null)
                .build();
    }

    private static PinEnterMode toPinEnterMode(CvmResultEnum cvmResult, @Nullable String onlinePinBlockHex) {
        if (onlinePinBlockHex != null && !onlinePinBlockHex.isEmpty()) {
            return PinEnterMode.ONLINE;
        }
        if (cvmResult == null) {
            return PinEnterMode.NO_CVM;
        }
        switch (cvmResult) {
            case CVM_ONLINE_PIN:
            case CVM_ONLINE_PIN_SIG:
                return PinEnterMode.ONLINE;
            case CVM_OFFLINE_PIN:
                return PinEnterMode.OFFLINE;
            case CVM_SIG:
                return PinEnterMode.SIGNATURE;
            case CVM_CONSUMER_DEVICE:
                return PinEnterMode.CUSTOMER_DEVICE;
            case CVM_NO_CVM:
            default:
                return PinEnterMode.NO_CVM;
        }
    }

    private static EmvTransResult toEmvTransResult(@Nullable TransResultEnum result) {
        if (result == null) {
            return EmvTransResult.EMV_ONLINE_REQUEST;
        }
        switch (result) {
            case RESULT_ONLINE_APPROVED:
                return EmvTransResult.ONLINE_APPROVED;
            case RESULT_ONLINE_DENIED:
            case RESULT_ONLINE_CARD_DENIED:
                return EmvTransResult.ONLINE_DENIED;
            case RESULT_OFFLINE_APPROVED:
                return EmvTransResult.OFFLINE_APPROVED;
            case RESULT_OFFLINE_DENIED:
                return EmvTransResult.OFFLINE_DENIED;
            case RESULT_REQ_ONLINE:
                return EmvTransResult.EMV_ONLINE_REQUEST;
            default:
                return EmvTransResult.ABORT_TERMINATED;
        }
    }

    @Nullable
    private String readKernelAsciiTlv(int tag) {
        byte[] value = readKernelTlv(tag);
        return value.length == 0 ? null : PaxCardData.asciiText(value);
    }

    private byte[] readKernelTlv(int tag) {
        if (activeCard != null && activeCard.isContactless()) {
            return kernel.contactless.getTlv(tag);
        }
        return kernel.contact.getTlv(tag);
    }

    @Override
    public void onRemoveCard() {
        LogUtils.d(TAG, "remove card");
    }

    @Override
    public void onDetect2ndTap() {
        String prompt = "Tap the same card again to finish";
        engine().apduTrace().note("PICC", "2nd tap requested — " + prompt);
        publish(TransactionStepEvent.builder(
                TransactionStep.WAITING_FOR_CARD).message(prompt)
                .put(TransactionStepEvent.KEY_RETRY_PROMPT, prompt).build());
        goToStep(EmvStep.SEARCH_CARD, prompt);
    }

    @Override
    public boolean needSeePhone() {
        boolean seePhone = clsLastNeedSeePhone;
        clsLastNeedSeePhone = false;
        return seePhone;
    }

    private void offlineApproved() {
        LogUtils.e(TAG, "Offline approval reached without the host — reporting online failed");
        engine().apduTrace().note("EMV", "offline approval without the host — online failed");
        finishError("Online Failed: not sent to the host");
    }

    private void onlineFailed() {
        AuthResult answer = bankAnswer();
        String reason = answer != null && answer.isFailed() && answer.getMessage() != null
                ? "Online Failed: " + answer.getMessage()
                : "Online Failed: no host response";
        finishError(reason);
    }

    private void offlineDenied(int resultCode) {
        completeDeclined("Offline Denied code=" + resultCode);
    }

    private void seePhone() {
        int retries = retryCount();
        if (retries >= MAX_TAP_RETRIES) {
            engine().apduTrace().note("PICC", "SEE PHONE again after " + retries
                    + " retries — declining");
            completeDeclined("See Phone: verification on the phone not completed");
            return;
        }
        engine().apduTrace().note("PICC", "SEE PHONE — verify on the phone, then tap again");
        retryWithMode(EntryMethod.CONTACTLESS, "See Phone: waiting for the re-tap",
                "See phone — verify on your phone, then tap again");
    }

    private void tryAnotherInterface() {
        retryWithMode(EntryMethod.CHIP,
                "Try Another Interface: retrying with contact", "Insert the card");
    }

    private void tryAgain() {
        int retries = retryCount();
        if (retries >= MAX_TAP_RETRIES) {
            LogUtils.w(TAG, "Try Again after " + retries + " retries — declining");
            engine().apduTrace().note("PICC", "card not read after " + retries
                    + " retries — declining");
            completeDeclined("Card not read — tried " + (retries + 1) + " times");
            return;
        }
        EntryMethod mode = activeConfig != null ? activeConfig.getMode()
                : EntryMethod.ANY;
        retryWithMode(mode, "Try Again: re-presenting card",
                "Card not read — tap again and hold the card still");
    }

    private void fallback() {
        pendingFallback = true;
        retryWithMode(EntryMethod.MAGNETIC, "Fallback: retrying with magstripe",
                "Chip not readable — swipe the card");
    }

    private void retryWithMode(EntryMethod mode, String reason, String prompt) {
        if (activeConfig == null) {
            finishError(reason + " — no active transaction");
            return;
        }
        LogUtils.i(TAG, reason);
        EasyLog.w("3.3", "PAX", reason + " (retries so far: " + retryCount() + ")");
        requestRetry(activeConfig.withMode(mode), prompt);
    }

    private void completeApproved(String result) {
        finishApproved(buildOutcomeEvent(TransactionStep.APPROVED,
                TransactionStepEvent.KEY_RESULT, result));
    }

    private void completeDeclined(String reason) {
        finishDeclined(buildOutcomeEvent(TransactionStep.DECLINED,
                TransactionStepEvent.KEY_ERROR, reason));
    }

    private TransactionStepEvent buildOutcomeEvent(TransactionStep step, String messageKey,
            String message) {
        return TransactionStepEvent.builder(step)
                .put(messageKey, message)
                .put(TransactionStepEvent.KEY_PAN, safe(tx.lastPan))
                .put(TransactionStepEvent.KEY_TVR, safe(tx.lastTvr))
                .put(TransactionStepEvent.KEY_TAC_DENIAL, safe(tx.lastTacDenial))
                .put(TransactionStepEvent.KEY_IAC_DENIAL, safe(tx.lastIacDenial))
                .put(TransactionStepEvent.KEY_ICC_DATA, safe(tx.lastIccData))
                .put(TransactionStepEvent.KEY_TSI, safe(tx.lastTsi))
                .put(TransactionStepEvent.KEY_ATC, safe(tx.lastAtc))
                .put(TransactionStepEvent.KEY_CRYPTOGRAM, safe(tx.lastCryptogram))
                .put(TransactionStepEvent.KEY_CID, safe(tx.lastCid))
                .build();
    }

    private void resetTransactionSummary() {
        tx.lastPan = null;
        tx.lastTvr = null;
        tx.lastTacDenial = null;
        tx.lastIacDenial = null;
        tx.lastIccData = null;
        tx.lastTsi = null;
        tx.lastAtc = null;
        tx.lastCryptogram = null;
        tx.lastCid = null;
    }

    private void captureTransactionSummary() {
        captureTransactionSummary(false);
    }

    /**
     * Reads the outcome summary from the kernel. {@code afterIssuerAuthentication}: the second
     * GENERATE AC (or the contactless issuer step) ran, so field 55 is read again from the kernel:
     * the request's field 55 (activeConfig) holds the first GENERATE AC's ARQC, TVR and ATC.
     * Before that, the request's field 55 is kept, as it was sent to the bank.
     */
    private void captureTransactionSummary(boolean afterIssuerAuthentication) {
        boolean contactless = activeCard != null && activeCard.isContactless();
        tx.lastPan = safe(contactless ? getContactlessPan() : getContactPan());
        tx.lastTvr = readKernelTlvHex(TagsTable.TVR);
        tx.lastTacDenial = readKernelTlvHex(TagsTable.TAC_DENIAL);
        tx.lastIacDenial = readKernelTlvHex(TagsTable.IAC_DENIAL);
        tx.lastTsi = readKernelTlvHex(TagsTable.TSI);
        tx.lastAtc = readKernelTlvHex(TagsTable.ATC);
        tx.lastCryptogram = readKernelTlvHex(TagsTable.APP_CRYPTO);
        tx.lastCid = readKernelTlvHex(TagsTable.CRYPTO);
        String sent = activeConfig != null ? activeConfig.getIccData() : null;
        if (afterIssuerAuthentication || sent == null) {
            String now = field55().hex();
            tx.lastIccData = now != null && !now.isEmpty() ? now : sent;
        } else {
            tx.lastIccData = sent;
        }
        EasyLog.i("8.1", "PAX", "outcome summary" + (afterIssuerAuthentication
                ? " after the 2nd GENERATE AC" : "") + ": cid=" + tx.lastCid
                + " cryptogram=" + EasyLog.len(tx.lastCryptogram) + " tvr=" + tx.lastTvr
                + " tsi=" + tx.lastTsi + " atc=" + tx.lastAtc
                + " iccData=" + EasyLog.len(tx.lastIccData));
    }

    @Nullable
    private String readKernelTlvHex(int tag) {
        byte[] value = readKernelTlv(tag);
        return value.length == 0 ? null : ConvertUtils.bcd2Str(value, value.length);
    }

    /** A line of the always-on log ({@link EasyLog}), source PAX. */
    private static void ez(String step, String message) {
        EasyLog.i(step, "PAX", message);
    }

    private static String timestamp() {
        return new SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(new Date());
    }

    /** The exception's message, or {@code fallback} when it has none. */
    private static String errorText(Exception e, String fallback) {
        return e.getMessage() != null ? e.getMessage() : fallback;
    }

    private static String safe(@Nullable String s) {
        return s == null ? "" : s;
    }
}
