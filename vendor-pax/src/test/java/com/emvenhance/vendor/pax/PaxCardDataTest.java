package com.emvenhance.vendor.pax;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class PaxCardDataTest {

    @Test
    public void expiryFromChipTrack2UsesTheDSeparator() {
        // Track 2 Equivalent Data (57) from a Visa contactless card without 5F24.
        assertEquals("3001", PaxCardData.expDateFromTrack2("4223223853635986D300122610000304"));
    }

    @Test
    public void expiryFromMagTrack2UsesTheEqualsSeparator() {
        assertEquals("2712", PaxCardData.expDateFromTrack2("5123456789012346=27121010000000000000"));
    }

    @Test
    public void noExpiryWithoutTrack2OrSeparator() {
        assertNull(PaxCardData.expDateFromTrack2(null));
        assertNull(PaxCardData.expDateFromTrack2(""));
        assertNull(PaxCardData.expDateFromTrack2("4223223853635986"));
        assertNull(PaxCardData.expDateFromTrack2("4223223853635986D30"));
    }
}
