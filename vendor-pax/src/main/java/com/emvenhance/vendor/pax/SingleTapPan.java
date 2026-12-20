package com.emvenhance.vendor.pax;

import androidx.annotation.Nullable;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The one owner of the PAN that links an external Single Tap ({@code processingCode = "03"}) to
 * the contactless sale before it. In SDK mode that sale has already ended (the card is handed to
 * the host before the bank answers), so this PAN is the only thing the "03" has from it.
 *
 * <p>The same rules as Single Tap inside one transaction ({@code singleTapPinEntered}): no "03"
 * without a tap before it, and one PIN per tap. Every start takes the PAN and forgets it, so a
 * "03" gets it once, a second "03" gets nothing, and any other start just drops it.
 */
final class SingleTapPan {

    private final AtomicReference<String> last = new AtomicReference<>();

    /** A contactless card was read: a "03" right after this sale enters the PIN for its PAN. */
    void cardRead(@Nullable String pan) {
        if (pan != null && !pan.isEmpty()) {
            last.set(pan);
        }
    }

    /** A transaction starts: the last tap's PAN (null when there is none), forgotten from here. */
    @Nullable
    String take() {
        return last.getAndSet(null);
    }
}
