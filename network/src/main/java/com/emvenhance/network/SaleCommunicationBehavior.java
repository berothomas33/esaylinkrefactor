package com.emvenhance.network;

import android.content.Context;
import android.util.Log;
import androidx.annotation.Nullable;

import com.emvenhance.core.emv.BerTlv;
import com.emvenhance.core.emv.EmvTransactionResult;
import com.emvenhance.core.card.EntryMethod;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.core.host.AuthResult;
import com.emvenhance.core.host.CommunicationBehavior;
import com.emvenhance.core.host.HostAnswer;
import com.emvenhance.core.host.TerminalKeys.Key;
import com.emvenhance.network.crypto.PedEnvelopeCrypto;
import com.emvenhance.network.model.AcknowledgementRequest;
import com.emvenhance.network.model.AcknowledgementResponse;
import com.emvenhance.network.model.GeneralRequest;
import com.emvenhance.network.model.GeneralResponse;
import com.emvenhance.network.model.RefundRequest;
import com.emvenhance.network.model.ReverseRequest;
import com.emvenhance.network.model.SaleExtraData;
import com.emvenhance.network.model.SaleRequest;
import com.emvenhance.network.model.SaleResponse;
import com.emvenhance.network.onboarding.OnboardingClient;
import com.emvenhance.network.onboarding.OnboardingState;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Single;
import okhttp3.ResponseBody;
import retrofit2.HttpException;
import retrofit2.Response;

public final class SaleCommunicationBehavior implements CommunicationBehavior {

    private static final int SUCCESS_STATUS_CODE = 200;
    private static final String TRANSACTION_TYPE_SALE = "PURCHASE";
    private static final String TRANSACTION_TYPE_REFUND = "REFUND";

    private static final String TAG = "SaleComm";
    private static final int LOG_CHUNK = 3500;

    private static final int CVM_NONE = 0;
    private static final int CVM_ONLINE_PIN = 2;
    private static final int CVM_OFFLINE_PIN = 3;

    private static final double NET_AMOUNT = 0.0;
    private static final String MASTERCARD_RID = "A000000004";
    /** The host's "PIN required" for a contactless Mastercard sale sent without one (old app). */
    static final int RC_SINGLE_TAP_PIN_REQUIRED = 90;
    static final String SINGLE_TAP = "ST";
    /**
     * Card acceptance's {@code ErrorCodes.AUTO_RESET}: the host no longer trusts this terminal's
     * onboarding (its keys). Answered as card acceptance does: re-onboard, then the call once more.
     */
    static final int HOST_AUTO_RESET = 999;

    private final HostApiConnection connection;
    private final OnboardingClient onboarding;
    private final OnboardingState onboardingState;
    private final HostSettings hostSettings;
    private final String sn;
    /**
     * The sale the host answered "PIN required" (Mastercard Single Tap), kept for its one resend:
     * the same asyncRequestId. One transaction at a time, on its thread.
     */
    @Nullable
    private SingleTapSale singleTapSale;
    private final Gson gson = new Gson();

    public SaleCommunicationBehavior(Context context, String sn) {
        this(HostApiClient.createForPayments(),
                new OnboardingClient(HostApiClient.createOnboardingForPayments()),
                new OnboardingState(context), new HostSettings(context), sn);
    }

    public SaleCommunicationBehavior(HostApiConnection connection, OnboardingClient onboarding,
            OnboardingState onboardingState, HostSettings hostSettings, String sn) {
        this.connection = connection;
        this.onboarding = onboarding;
        this.onboardingState = onboardingState;
        this.hostSettings = hostSettings;
        this.sn = sn;
    }

    @Override
    public Single<AuthResult> connectToHost(TransactionConfig config) {
        return Single.fromCallable(() -> {
            try {
                return send(config);
            } catch (RuntimeException e) {
                return answerOf(e);
            }
        });
    }

    /**
     * Mastercard Single Tap: the sale this class answered "PIN required" ({@link #singleTapSale}),
     * sent again with the PIN, with its first headers and id. The terminal calls it right after
     * that answer, so the sale is always kept here.
     */
    @Override
    public Single<AuthResult> resendWithPin(TransactionConfig config) {
        return Single.fromCallable(() -> {
            try {
                EmvTransactionResult emvResult = emvResultOf(config);
                SingleTapSale resend = singleTapSale;
                singleTapSale = null;
                Log.i(TAG, "Single Tap: the same sale again with the PIN — same id");
                return callSale(resend.headers, config, emvResult, resend.asyncRequestId,
                        SINGLE_TAP, false);
            } catch (RuntimeException e) {
                return answerOf(e);
            }
        });
    }

    static AuthResult answerOf(Throwable e) {
        String message = e.getMessage();
        if (e instanceof HostNotReachedException) {
            return AuthResult.notSent(message != null ? message
                    : "Online failed: not sent to the host");
        }
        return AuthResult.failed(message != null ? message : "Online failed");
    }

    private AuthResult send(TransactionConfig config) {
        String notSent = whyNotSent(config);
        if (notSent != null) {
            Log.w(TAG, notSent + " — not sent to the host");
            return AuthResult.notSent(notSent);
        }
        EmvTransactionResult emvResult = emvResultOf(config);
        singleTapSale = null;   // a new sale: nothing kept from an earlier Single Tap
        if (!onboardingState.isOfflineOnboarded()) {
            throw new HostNotReachedException(
                    "Onboarding not completed — no TDK / TPK in the PED to seal the request with");
        }
        if (onboardingState.getAccessToken() == null) {
            throw new HostNotReachedException(
                    "No access token on file — onboarding must complete before a sale can go online");
        }

        String accessToken;
        try {
            accessToken = await(validAccessToken());
        } catch (RuntimeException e) {
            return answerOf(notReached("Token refresh", unwrapped(e)));
        }
        Map<String, String> headers = HostHeaders.buildAuthenticated(sn, accessToken);
        String asyncRequestId = config.getAsyncRequestId() != null
                ? config.getAsyncRequestId() : UUID.randomUUID().toString();
        return callSale(headers, config, emvResult, asyncRequestId, null, false);
    }

    private static EmvTransactionResult emvResultOf(TransactionConfig config) {
        EmvTransactionResult emvResult = config.getEmvResult();
        if (emvResult == null) {
            throw new HostNotReachedException(
                    "No EmvTransactionResult on TransactionConfig — the vendor EmvBehavior must "
                            + "attach one (see TransactionConfig#withEmvResult) before going online");
        }
        return emvResult;
    }

    static Throwable unwrapped(RuntimeException e) {
        return e.getClass() == RuntimeException.class && e.getCause() != null ? e.getCause() : e;
    }

    @Nullable
    private static String whyNotSent(TransactionConfig config) {
        TransactionType type = config.getType();
        if (type == TransactionType.REFUND) {
            String reference = config.getReferenceNumber();
            if (reference == null || reference.trim().isEmpty()) {
                return "Refund needs the original sale's reference number";
            }
            return null;
        }
        if (type != TransactionType.SALE) {
            return type.getLabel() + " isn't supported online yet";
        }
        return null;
    }

    @Override
    public Completable acknowledge(TransactionConfig sent) {
        return Completable.fromAction(() -> {
            Map<String, String> headers = closingHeaders(sent, "Acknowledgement");
            if (headers == null) {
                return;
            }
            AcknowledgementResponse response = await(connection.acknowledgement(headers,
                    new AcknowledgementRequest(sent.getAsyncRequestId(), hostTransactionType(sent))));
            checkStatus("Acknowledgement", response.getStatusCode(), response.getMessage());
        });
    }

    @Override
    public Completable reverse(TransactionConfig sent) {
        return Completable.fromAction(() -> {
            Map<String, String> headers = closingHeaders(sent, "Reversal");
            if (headers == null) {
                return;
            }
            ReverseRequest request = new ReverseRequest(sent.getAsyncRequestId(), hostTransactionType(sent));
            GeneralResponse response;
            try {
                response = await(connection.reverse(headers, request));
            } catch (RuntimeException e) {
                String accessToken = hostStatusCode(e) == HOST_AUTO_RESET
                        ? await(reOnboard("Reversal")).orElse(null) : null;
                if (accessToken == null) {
                    throw e;
                }
                response = await(connection.reverse(
                        withMToken(HostHeaders.buildAuthenticated(sn, accessToken)), request));
            }
            checkStatus("Reversal", response.getStatusCode(), response.getMessage());
        });
    }

    @Nullable
    private Map<String, String> closingHeaders(TransactionConfig sent, String what) {
        if (sent.getAsyncRequestId() == null || whyNotSent(sent) != null) {
            Log.i(TAG, what + " not sent: the request never went to the host");
            return null;
        }
        return withMToken(HostHeaders.buildAuthenticated(sn, await(validAccessToken())));
    }

    /** The access token, refreshed when due; a 999 on the refresh re-onboards (card acceptance). */
    private Single<String> validAccessToken() {
        return onboarding.ensureValidAccessToken(HostHeaders.build(sn), onboardingState)
                .onErrorResumeNext(e -> {
                    Throwable cause = e instanceof RuntimeException ? unwrapped((RuntimeException) e) : e;
                    if (hostStatusCode(cause) != HOST_AUTO_RESET) {
                        return Single.error(asRuntime(cause));
                    }
                    return reOnboard("Token refresh")
                            .flatMap(accessToken -> accessToken
                                    .map(token -> Single.just(token))
                                    .orElseGet(() -> Single.error(asRuntime(cause))));
                });
    }

    private static RuntimeException asRuntime(Throwable e) {
        return e instanceof RuntimeException ? (RuntimeException) e : new SaleException(e.getMessage(), e);
    }

    /**
     * Card acceptance's auto re-onboarding ({@code autoReset} + {@code AutoReOnboardingManager}):
     * the whole onboarding again — new MAK, TDK, TPK, service account, token. Composed as Rx;
     * the caller decides where to await it. The new access token, or {@link Optional#empty()}
     * when it failed (the terminal is then not onboarded: later sales are not sent).
     */
    private Single<Optional<String>> reOnboard(String what) {
        return Single.defer(() -> {
            Log.w(TAG, what + ": host code " + HOST_AUTO_RESET + " — re-onboarding, then the call once more");
            return onboarding.runOfflineCycle(sn, onboardingState)
                    .map(result -> {
                        String accessToken = result.getAccessToken();
                        Log.i(TAG, what + ": re-onboarded — sending once more");
                        return Optional.ofNullable(accessToken);
                    })
                    .onErrorResumeNext(e -> {
                        Throwable cause = e instanceof RuntimeException ? unwrapped((RuntimeException) e) : e;
                        Log.w(TAG, what + ": re-onboarding failed (" + cause.getMessage() + ") — "
                                + what + " fails");
                        return Single.just(Optional.<String>empty());
                    });
        });
    }

    /**
     * The status card acceptance reads from a failed call ({@code ErrorUtils.handleHttpException}):
     * the HTTP code for 401 and ≥ 408 (so an HTTP 999 too), the error body's {@code statusCode}
     * for 400 / 402–407, HTTP 404 when there is no error body at all, -1 otherwise. Reads
     * (consumes) the error body.
     */
    static int hostStatusCode(Throwable e) {
        if (!(e instanceof HttpException)) {
            return -1;
        }
        HttpException http = (HttpException) e;
        int code = http.code();
        if (code == 401 || code >= 408) {
            return code;
        }
        Response<?> response = http.response();
        ResponseBody body = response != null ? response.errorBody() : null;
        if (body == null) {
            return code == 404 ? 404 : -1;
        }
        try {
            JsonObject json = new Gson().fromJson(body.string(), JsonObject.class);
            JsonElement statusCode = json != null ? json.get("statusCode") : null;
            return statusCode != null && statusCode.isJsonPrimitive() ? statusCode.getAsInt() : -1;
        } catch (Exception parseFailed) {
            return -1;
        }
    }

    private static <T> T await(Single<T> call) {
        try {
            return call.blockingGet();
        } catch (RuntimeException e) {
            Throwable cause = unwrapped(e);
            throw cause instanceof RuntimeException
                    ? (RuntimeException) cause : new SaleException(cause.getMessage(), cause);
        }
    }

    private static boolean isRefund(TransactionConfig config) {
        return config.getType() == TransactionType.REFUND;
    }

    private static String hostTransactionType(TransactionConfig config) {
        return isRefund(config) ? TRANSACTION_TYPE_REFUND : TRANSACTION_TYPE_SALE;
    }

    private Map<String, String> withMToken(Map<String, String> headers) {
        Map<String, String> withToken = new HashMap<>(headers);
        withToken.put("mToken", hostSettings.getMToken());
        return withToken;
    }

    static void checkStatus(String what, int statusCode, @Nullable String message) {
        if (statusCode != SUCCESS_STATUS_CODE) {
            throw new SaleException(what + " failed (" + statusCode + "): "
                    + (message != null ? message : "no message"));
        }
    }

    private AuthResult callSale(Map<String, String> headers, TransactionConfig config,
            EmvTransactionResult emvResult, String asyncRequestId, @Nullable String singleTap,
            boolean afterReOnboarding) {
        boolean refund = isRefund(config);
        String step = refund ? "Refund" : "Sale";
        GeneralRequest saleRequest =
                prepareSaleRequest(config, emvResult, asyncRequestId, step, singleTap);
        Map<String, String> withToken = withMToken(headers);
        SaleResponse saleResponse;
        try {
            GeneralResponse generalResponse = refund
                    ? connection.refund(withToken, saleRequest).blockingGet()
                    : connection.sale(withToken, saleRequest).blockingGet();
            saleResponse = decrypted(generalResponse, step, SaleResponse.class);
            logSaleAnswer(step, saleResponse);
        } catch (RuntimeException e) {
            Throwable cause = unwrapped(e);
            if (!afterReOnboarding && hostStatusCode(cause) == HOST_AUTO_RESET) {
                String accessToken = await(reOnboard(step)).orElse(null);
                if (accessToken != null) {
                    return callSale(HostHeaders.buildAuthenticated(sn, accessToken), config, emvResult,
                            asyncRequestId, singleTap, true);
                }
            }
            return answerOf(classify(step, cause));
        }
        if (singleTapPinRequired(saleResponse.getResponseCode(), config, emvResult)) {
            singleTapSale = new SingleTapSale(asyncRequestId, headers);
            Log.i(TAG, "Single Tap: the host asks for the PIN (RC " + RC_SINGLE_TAP_PIN_REQUIRED + ")");
            return AuthResult.pinRequired(String.valueOf(RC_SINGLE_TAP_PIN_REQUIRED),
                    saleResponse.getResponseMessage() != null
                            ? saleResponse.getResponseMessage() : "PIN required");
        }
        return toAuthResult(saleResponse);
    }

    /**
     * Mastercard Single Tap: RC 90 for a contactless Mastercard sale sent without a PIN. With a
     * PIN (the resend) RC 90 is a plain decline — never a second PIN request.
     */
    static boolean singleTapPinRequired(@Nullable Integer responseCode, TransactionConfig config,
            EmvTransactionResult emvResult) {
        String aid = emvResult.getAid();
        return responseCode != null && responseCode == RC_SINGLE_TAP_PIN_REQUIRED
                && !isRefund(config)
                && emvResult.getEntryMethod() == EntryMethod.CONTACTLESS
                && pinBlockToSend(config) == null
                && aid != null && aid.toUpperCase(Locale.US).startsWith(MASTERCARD_RID);
    }

    private static final class SingleTapSale {
        final String asyncRequestId;
        final Map<String, String> headers;

        SingleTapSale(String asyncRequestId, Map<String, String> headers) {
            this.asyncRequestId = asyncRequestId;
            this.headers = headers;
        }
    }

    private GeneralRequest prepareSaleRequest(TransactionConfig config, EmvTransactionResult emvResult,
            String asyncRequestId, String step, @Nullable String singleTap) {
        Object body = isRefund(config)
                ? buildRefundRequest(config, emvResult) : buildSaleRequest(config, emvResult, singleTap);
        String encSerializedRequest = encrypted(step.toUpperCase(Locale.US) + "_REQUEST", body,
                step.toLowerCase(Locale.US));
        logSerialized("CHIP_DATA (field 55 sent)", String.valueOf(config.getIccData()));
        return GeneralRequest.forSale(encSerializedRequest, asyncRequestId, pinBlockToSend(config));
    }

    /** The body sealed with the TDK in the PED (RKI), as card acceptance's encryptData. */
    private String encrypted(String logLabel, Object body, String what) {
        String serialized = gson.toJson(body);
        logSerialized(logLabel, serialized);
        try {
            return PedEnvelopeCrypto.encrypt(Key.TDK, serialized);
        } catch (RuntimeException e) {
            throw new HostNotReachedException("Failed to seal the " + what + " request with the TDK", e);
        }
    }

    static RuntimeException classify(String step, Throwable e) {
        if (e instanceof HostNotReachedException || e instanceof SaleException) {
            return (RuntimeException) e;
        }
        if (e instanceof HttpException && isRefusedCaller(((HttpException) e).code())) {
            return notReached(step, e);
        }
        if (e instanceof ConnectException || e instanceof UnknownHostException) {
            return notReached(step, e);
        }
        String message = named(step, e);
        Log.w(TAG, message + " — may have reached the host");
        return new SaleException(message, e);
    }

    private static boolean isRefusedCaller(int status) {
        return status == 401 || status == 403;
    }

    private static HostNotReachedException notReached(String step, Throwable e) {
        String message = named(step, e);
        Log.w(TAG, message + " — the host could not have approved it");
        return new HostNotReachedException(message, e);
    }

    private static String named(String step, Throwable e) {
        String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        return message.startsWith(step) ? message : step + ": " + message;
    }

    private <T> T decrypted(GeneralResponse response, String step, Class<T> type) {
        if (response.getStatusCode() != SUCCESS_STATUS_CODE || response.getData() == null
                || response.getData().getEncSerializedResponse() == null) {
            String message = response.getMessage() != null ? response.getMessage() : step + " failed";
            String error = step + " failed (" + response.getStatusCode() + "): " + message;
            Log.w(TAG, error);
            throw isRefusedCaller(response.getStatusCode())
                    ? new HostNotReachedException(error) : new SaleException(error);
        }
        try {
            String decrypted = PedEnvelopeCrypto.decrypt(Key.TDK, response.getData().getEncSerializedResponse());
            logSerialized(step.toUpperCase(Locale.US) + "_RESPONSE", decrypted);
            return gson.fromJson(decrypted, type);
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new SaleException("Failed to open the " + step + " response with the TDK", e);
        }
    }

    private static void logSaleAnswer(String step, SaleResponse response) {
        if (!BuildConfig.DEBUG) {
            return;
        }
        Log.i(TAG, saleAnswerLine(step, response));
    }

    static String saleAnswerLine(String step, SaleResponse response) {
        String chip = response.getChipData();
        return step.toUpperCase(Locale.US) + "_RESPONSE decoded:"
                + " RC=" + response.getResponseCode()
                + " message=" + response.getResponseMessage()
                + " authCode=" + response.getAuthCode()
                + " rrn=" + response.getReferenceNumber()
                + " | chipData 91(ARPC)=" + hexOf(BerTlv.findTag(chip, "91"))
                + " 8A(ARC)=" + hexOf(BerTlv.findTag(chip, "8A"))
                + " 71=" + hexOf(BerTlv.findTag(chip, "71"))
                + " 72=" + hexOf(BerTlv.findTag(chip, "72"));
    }

    private static String hexOf(@Nullable byte[] value) {
        if (value == null) {
            return "none";
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : value) {
            hex.append(String.format(Locale.US, "%02X", b));
        }
        return hex.toString();
    }

    private static void logSerialized(String label, String json) {
        if (!BuildConfig.DEBUG) {
            return;
        }
        String header = label + ":Serialized: ";
        if (json.length() <= LOG_CHUNK) {
            Log.i(TAG, header + json);
            return;
        }
        int parts = (json.length() + LOG_CHUNK - 1) / LOG_CHUNK;
        for (int i = 0; i < parts; i++) {
            int from = i * LOG_CHUNK;
            Log.i(TAG, header + "(" + (i + 1) + "/" + parts + ") "
                    + json.substring(from, Math.min(json.length(), from + LOG_CHUNK)));
        }
    }

    private static final class CardFields {
        int expirationMonth;
        int expirationYear;
        String trailer = "";
    }

    private static CardFields cardFields(EmvTransactionResult emvResult) {
        CardFields fields = new CardFields();
        String expDate = emvResult.getExpDate();
        if (expDate != null && expDate.length() >= 4) {
            try {
                fields.expirationYear = Integer.parseInt(expDate.substring(0, 2));
                fields.expirationMonth = Integer.parseInt(expDate.substring(2, 4));
            } catch (NumberFormatException ignored) {
            }
        }

        String pan = emvResult.getPan();
        String track2 = emvResult.getTrack2();
        if (track2 != null && pan != null && expDate != null) {
            String prefix = pan + "D" + expDate;
            if (track2.length() > prefix.length() && track2.startsWith(prefix)) {
                fields.trailer = track2.substring(prefix.length());
            }
        }
        return fields;
    }

    private String extraDataJson(TransactionConfig config, EmvTransactionResult emvResult) {
        SaleExtraData extraData = new SaleExtraData(
                emvResult.getAid() != null ? emvResult.getAid() : "",
                emvResult.getEmvAppName() != null ? emvResult.getEmvAppName() : "",
                emvResult.getIssuerName(),
                pinEnterMode(config, emvResult),
                emvResult.getCardHolderName(),
                cardTypeLabel(emvResult.getEntryMethod()));
        return gson.toJson(extraData);
    }

    SaleRequest buildSaleRequest(TransactionConfig config, EmvTransactionResult emvResult) {
        return buildSaleRequest(config, emvResult, null);
    }

    SaleRequest buildSaleRequest(TransactionConfig config, EmvTransactionResult emvResult,
            @Nullable String singleTap) {
        CardFields card = cardFields(emvResult);

        double amountMajor = config.getAmountMinor() / 100.0;

        return new SaleRequest(
                amountMajor,
                NET_AMOUNT,
                cvmCode(config, emvResult),
                emvResult.getPan(),
                pinBlockToSend(config),
                config.getIccData(),
                card.expirationMonth,
                card.expirationYear,
                card.trailer,
                PosEntryModeCodes.forEntryMethod(emvResult.getEntryMethod()),
                cardType(emvResult),
                dcc(emvResult),
                singleTap,
                extraDataJson(config, emvResult));
    }

    RefundRequest buildRefundRequest(TransactionConfig config, EmvTransactionResult emvResult) {
        CardFields card = cardFields(emvResult);
        return new RefundRequest(
                config.getReferenceNumber() != null ? config.getReferenceNumber().trim() : "",
                config.getAmountMinor() / 100.0,
                cvmCode(config, emvResult),
                emvResult.getPan(),
                pinBlockToSend(config),
                config.getIccData(),
                card.expirationMonth,
                card.expirationYear,
                PosEntryModeCodes.forEntryMethod(emvResult.getEntryMethod()),
                cardType(emvResult),
                card.trailer,
                dcc(emvResult),
                null,
                extraDataJson(config, emvResult));
    }

    static int cvmCode(TransactionConfig config, EmvTransactionResult emvResult) {
        if (pinBlockToSend(config) != null) {
            return CVM_ONLINE_PIN;
        }
        if (emvResult.isHasPin()) {
            return CVM_OFFLINE_PIN;
        }
        return CVM_NONE;
    }

    @Nullable
    static String pinBlockToSend(TransactionConfig config) {
        String pinBlock = config.getOnlinePinBlock();
        return pinBlock == null || pinBlock.trim().isEmpty() ? null : pinBlock;
    }

    static String pinEnterMode(TransactionConfig config, EmvTransactionResult emvResult) {
        switch (cvmCode(config, emvResult)) {
            case CVM_ONLINE_PIN:
                return "ONLINE";
            case CVM_OFFLINE_PIN:
                return "OFFLINE";
            default:
                return "NO_CVM";
        }
    }

    @Nullable
    static String cardType(EmvTransactionResult emvResult) {
        String issuerName = emvResult.getIssuerName();
        return issuerName != null ? issuerName.toUpperCase(Locale.US) : null;
    }

    static String dcc(EmvTransactionResult emvResult) {
        String aid = emvResult.getAid();
        return aid != null && aid.toUpperCase(Locale.US).startsWith(MASTERCARD_RID) ? "true" : "false";
    }

    private static String cardTypeLabel(EntryMethod mode) {
        switch (mode) {
            case CHIP:
                return "CHIP";
            case CONTACTLESS:
                return "CLSS";
            case MAGNETIC:
                return "SWIPE";
            case MANUAL:
                return "MANUAL";
            default:
                return "CHIP";
        }
    }

    /** The rules live in core's HostAnswer, shared with the SDK's completeTransaction. */
    private static AuthResult toAuthResult(SaleResponse response) {
        Integer code = response.getResponseCode();
        return HostAnswer.fromChipData(code != null ? String.valueOf(code) : null,
                response.getAuthCode(), response.getResponseMessage(), response.getChipData());
    }
}
