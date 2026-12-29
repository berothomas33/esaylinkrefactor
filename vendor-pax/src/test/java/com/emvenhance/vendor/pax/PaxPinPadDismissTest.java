package com.emvenhance.vendor.pax;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

/**
 * Closing the PIN pad never ends the app. On a device, an offline PIN sale closed the card
 * screen with the pad still over it; Android removed the pad's window, and the later
 * Dialog.dismiss threw "not attached to window manager" on the main thread and killed the host
 * app. Mutation check: drop the catch in PaxPinPad.dismissSafely and
 * aWindowAlreadyGoneDoesNotThrow fails.
 */
public class PaxPinPadDismissTest {

    @Test
    public void aShownPadIsDismissed() {
        AtomicInteger dismissed = new AtomicInteger();
        assertTrue(PaxPinPad.dismissSafely(dismissed::incrementAndGet));
        assertEquals(1, dismissed.get());
    }

    @Test
    public void aWindowAlreadyGoneDoesNotThrow() {
        assertFalse(PaxPinPad.dismissSafely(() -> {
            throw new IllegalArgumentException(
                    "View=DecorView not attached to window manager");
        }));
    }
}
