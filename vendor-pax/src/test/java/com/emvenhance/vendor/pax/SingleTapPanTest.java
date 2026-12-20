package com.emvenhance.vendor.pax;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class SingleTapPanTest {

    private static final String TAP = "5413000000000001";
    private static final String OTHER_TAP = "5413000000000019";

    @Test
    public void noTapBeforeTheStartGivesNothing() {
        // A "03" with nothing before it (process restart, or another start in between) must be
        // refused, never turned into a card search.
        assertNull(new SingleTapPan().take());
    }

    @Test
    public void theTapPanIsGivenOnceOnly() {
        SingleTapPan pan = new SingleTapPan();
        pan.cardRead(TAP);
        assertEquals(TAP, pan.take());
        // A second "03" for the same tap, or any later start, gets nothing.
        assertNull(pan.take());
    }

    @Test
    public void theLatestTapWins() {
        SingleTapPan pan = new SingleTapPan();
        pan.cardRead(TAP);
        pan.cardRead(OTHER_TAP);
        assertEquals(OTHER_TAP, pan.take());
    }

    @Test
    public void aReadWithoutPanKeepsNothing() {
        SingleTapPan pan = new SingleTapPan();
        pan.cardRead(null);
        pan.cardRead("");
        assertNull(pan.take());
    }
}
