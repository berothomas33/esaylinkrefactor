package com.emvenhance.vendor;

import android.app.Application;
import androidx.annotation.NonNull;
import com.pax.commonlib.application.BaseApplication;

/**
 * The PAX vendor's application seam.
 *
 * <p>An app that owns its {@code Application} class (the demo app) extends this. An app that
 * already has its own {@code Application} (an SDK host) calls {@link #attach(Application)} instead,
 * so the PAX SDK still gets the application context it reads everywhere.
 */
public class VendorApplication extends BaseApplication {

    /** Hands a host {@link Application} that does not extend this class to the PAX SDK. */
    public static void attach(@NonNull Application application) {
        BaseApplication.installHostApplication(application);
    }
}
