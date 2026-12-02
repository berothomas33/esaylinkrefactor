package com.emvenhance.network;

import android.util.Log;

import com.emvenhance.network.env.EnvironmentProvider;
import com.emvenhance.network.onboarding.OnboardingApiConnection;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import okhttp3.OkHttpClient;
import okhttp3.logging.HttpLoggingInterceptor;
import retrofit2.Retrofit;
import retrofit2.adapter.rxjava3.RxJava3CallAdapterFactory;
import retrofit2.converter.gson.GsonConverterFactory;

public final class HostApiClient {

    private static final String TAG = "HostApiClient";

    private static final long TIMEOUT_SECONDS = 75;
    private static final long PAYMENT_CALL_TIMEOUT_SECONDS = 45;
    private static final long NO_CALL_TIMEOUT = 0;

    private HostApiClient() {
    }

    public static HostApiConnection create() {
        return create(HostApiConnection.class, NO_CALL_TIMEOUT);
    }

    public static OnboardingApiConnection createOnboarding() {
        return create(OnboardingApiConnection.class, NO_CALL_TIMEOUT);
    }

    public static HostApiConnection createForPayments() {
        return create(HostApiConnection.class, PAYMENT_CALL_TIMEOUT_SECONDS);
    }

    public static OnboardingApiConnection createOnboardingForPayments() {
        return create(OnboardingApiConnection.class, PAYMENT_CALL_TIMEOUT_SECONDS);
    }

    private static <T> T create(Class<T> service, long callTimeoutSeconds) {
        HttpLoggingInterceptor logging = new HttpLoggingInterceptor();
        logging.setLevel(HttpLoggingInterceptor.Level.BODY);

        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(callTimeoutSeconds, TimeUnit.SECONDS)
                .addInterceptor(logging);
        if (BuildConfig.DEBUG) {
            trustAllCertificates(builder);
        }
        OkHttpClient client = builder.build();

        Retrofit retrofit = new Retrofit.Builder()
                .baseUrl(EnvironmentProvider.getBaseUrl())
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .addCallAdapterFactory(callTimeoutSeconds == NO_CALL_TIMEOUT
                        ? RxJava3CallAdapterFactory.create()
                        : RxJava3CallAdapterFactory.createSynchronous())
                .build();

        return retrofit.create(service);
    }

    /**
     * As the old app's {@code EmvApiClient.getUnsafeOkHttpClient}: the test hosts
     * ({@code *.alahlymomkn.local}) carry an internal / self-signed certificate the device does
     * not trust, so a DEBUG build accepts any certificate and any hostname. Release builds never
     * reach this: their certificates are checked as usual. Fails loudly (no silent fallback)
     * if the SSL context cannot be made.
     */
    private static void trustAllCertificates(OkHttpClient.Builder builder) {
        X509TrustManager trustAll = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
        try {
            SSLContext ssl = SSLContext.getInstance("TLS");
            ssl.init(null, new TrustManager[] {trustAll}, new SecureRandom());
            builder.sslSocketFactory(ssl.getSocketFactory(), trustAll);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("DEBUG trust-all SSL context could not be made", e);
        }
        builder.hostnameVerifier((hostname, session) -> true);
        Log.w(TAG, "DEBUG build: server certificates and hostnames are NOT checked");
    }
}
