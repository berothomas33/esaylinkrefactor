package com.emvenhance.core.cardholder;

import androidx.annotation.LayoutRes;

/**
 * The custom PIN pad layout, handed from the app to the vendor. The layout lives in the app
 * module (its R is not visible to the vendor modules); the app sets it once at start-up,
 * before {@code TerminalFactory.create}, and a vendor that can draw its own PIN pad (PAX:
 * {@code PaxPinPad}) inflates it. Same seam as {@code OnboardingState.useMasterKey}.
 *
 * <p>0 (never set) = no custom layout: the PED's own keyboard, as before.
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
