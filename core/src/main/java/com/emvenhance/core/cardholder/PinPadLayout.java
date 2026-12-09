package com.emvenhance.core.cardholder;

import androidx.annotation.LayoutRes;

/**
 * An optional override of the custom PIN pad layout, handed from the app to the vendor. A vendor
 * that can draw its own PIN pad ships a default (PAX: vendor-pax's general_input_dialog, inflated
 * by {@code PaxPinPad}); an app that wants a different pad sets its layout once at start-up,
 * before {@code TerminalFactory.create}. Same seam as {@code OnboardingState.useMasterKey}.
 *
 * <p>0 (never set) = the vendor's own layout.
 */
public final class PinPadLayout {

    @LayoutRes
    private static int layout;

    private PinPadLayout() {
    }

    public static void use(@LayoutRes int layoutRes) {
        layout = layoutRes;
    }

    @LayoutRes
    public static int get() {
        return layout;
    }
}
