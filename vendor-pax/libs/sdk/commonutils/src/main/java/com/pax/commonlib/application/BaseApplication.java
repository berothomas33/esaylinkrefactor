/*
 * ===========================================================================================
 * = COPYRIGHT
 *          PAX Computer Technology(Shenzhen) CO., LTD PROPRIETARY INFORMATION
 *   This software is supplied under the terms of a license agreement or nondisclosure
 *   agreement with PAX Computer Technology(Shenzhen) CO., LTD and may not be copied or
 *   disclosed except in accordance with the terms in that agreement.
 *     Copyright (C) 2019-? PAX Computer Technology(Shenzhen) CO., LTD All rights reserved.
 * Description: // Detail description about the function of this module,
 *             // interfaces with the other modules, and dependencies.
 * Revision History:
 * Date	                 Author	                Action
 * 20200318  	         xieYb                  Create
 * ===========================================================================================
 */
package com.pax.commonlib.application;

import android.app.Application;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.multidex.MultiDex;
import com.pax.commonlib.json.FastJson;
import com.pax.commonlib.json.JsonProxy;
import com.pax.commonlib.utils.ThreadPoolManager;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

/**
 * PAX SDK's process-wide host.
 *
 * <p>Historically the PAX SDK required the host {@code Application} to extend this class, because
 * every helper reads {@link #getAppContext()}. That is a problem for an AAR dropped into a host
 * that already has its own {@code Application}. {@link #installHostApplication(Application)} lets
 * the orchestrator hand us a plain {@link Application} instead, and the shared handler / executor
 * / JSON bootstrap runs either way.
 */
public class BaseApplication extends Application {

    private static BaseApplication mBaseApplication;
    @Nullable
    private static Application hostApplication;
    @Nullable
    private static Handler handler;
    @Nullable
    private static ExecutorService backgroundExecutor;
    private static volatile boolean bootstrapped;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        mBaseApplication = this;
        bootstrap();
    }

    /**
     * Installs a host {@link Application} that does not extend this class. Safe to call once at
     * startup; subsequent calls are ignored.
     */
    public static void installHostApplication(@NonNull Application application) {
        hostApplication = application;
        bootstrap();
    }

    private static synchronized void bootstrap() {
        if (bootstrapped) {
            return;
        }
        bootstrapped = true;
        ThreadPoolManager.getInstance().getExecutor().prestartAllCoreThreads();
        backgroundExecutor = ThreadPoolManager.getInstance().getExecutor();
        handler = new Handler(Looper.getMainLooper());
        backgroundExecutor.execute(() -> {
            JsonProxy.getInstance().init(new FastJson());
            Context context = getAppContext();
            if (context != null) {
                MultiDex.install(context);
            }
        });
    }

    /**
     * The PAX SDK's application context. Returns the real host application whether or not it
     * extends {@link BaseApplication}.
     */
    @Nullable
    public static Context getAppContext() {
        return mBaseApplication != null ? mBaseApplication : hostApplication;
    }

    /** Posts to the main thread, falling back to a fresh main-looper handler. */
    public static void postOnUiThread(final Runnable runnable) {
        Handler h = handler;
        if (h != null) {
            h.post(runnable);
        } else {
            new Handler(Looper.getMainLooper()).post(runnable);
        }
    }

    public static void postOnUiThreadDelayed(final Runnable runnable, long delayMillis) {
        Handler h = handler;
        if (h != null) {
            h.postDelayed(runnable, delayMillis);
        } else {
            new Handler(Looper.getMainLooper()).postDelayed(runnable, delayMillis);
        }
    }

    public static void postInBackground(final Runnable runnable) {
        ExecutorService executor = backgroundExecutor;
        if (executor != null) {
            executor.execute(runnable);
        } else {
            new Thread(runnable, "PaxBackground").start();
        }
    }

    public void runOnUiThread(final Runnable runnable) {
        postOnUiThread(runnable);
    }

    public void runOnUiThreadDelay(final Runnable runnable, long delayMillis) {
        postOnUiThreadDelayed(runnable, delayMillis);
    }

    public void runInBackground(final Runnable runnable) {
        postInBackground(runnable);
    }

    public <V> Future<V> runInBackground(final Callable<V> callable) {
        ExecutorService executor = backgroundExecutor;
        if (executor != null) {
            return executor.submit(callable);
        }
        return new java.util.concurrent.FutureTask<V>(callable) {{
            new Thread(this, "PaxBackgroundCallable").start();
        }};
    }
}
