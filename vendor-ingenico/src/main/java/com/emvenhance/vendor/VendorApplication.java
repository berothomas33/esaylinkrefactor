package com.emvenhance.vendor;

import android.app.Application;
import androidx.annotation.NonNull;

public class VendorApplication extends Application {

    /** Host apps with their own {@code Application} call this; this vendor needs nothing from it. */
    public static void attach(@NonNull Application application) {
    }
}
