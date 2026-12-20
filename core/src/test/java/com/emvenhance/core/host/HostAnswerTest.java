package com.emvenhance.core.host;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The bank's answer read the same for :network and the SDK (the rules :network always had). */
public class HostAnswerTest {

    /** The host's chip data: 91 (ARPC, 8 bytes), 71 and 72 (one script each). */
    private static final String CHIP_DATA = "910811223344556677888A023030" + "7103AABBCC" + "7202DDEE";

    @Test
    public void noResponseCodeIsFailed() {
        assertTrue(HostAnswer.fromChipData(null, "123456", null, CHIP_DATA).isFailed());
        assertTrue(HostAnswer.fromChipData("", "123456", null, CHIP_DATA).isFailed());
        assertTrue(HostAnswer.fromChipData("  ", "123456", null, CHIP_DATA).isFailed());
    }

    @Test
    public void zeroIsApprovedWith00AndTheIssuerDataFromTheChipData() {
        for (String zero : new String[] {"0", "00"}) {
            AuthResult a = HostAnswer.fromChipData(zero, "123456", null, CHIP_DATA);
            assertTrue(zero, a.isApproved());
            assertEquals("00", a.getResponseCode());
            assertEquals("123456", a.getAuthCode());
            assertArrayEquals(new byte[] {0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88},
                    a.getArpc());
            // values, as :network always passed them: AABBCC then DDEE
            assertArrayEquals(new byte[] {(byte) 0xAA, (byte) 0xBB, (byte) 0xCC,
                    (byte) 0xDD, (byte) 0xEE}, a.getIssuerScript());
        }
    }

    @Test
    public void anApprovalWithNoAuthCodeHasAnEmptyOne() {
        assertEquals("", HostAnswer.fromChipData("0", null, null, CHIP_DATA).getAuthCode());
    }

    @Test
    public void anyOtherCodeIsDeclinedWithTheCodeAsItCame() {
        for (String code : new String[] {"05", "51", "5", "Z3", "-1"}) {
            AuthResult a = HostAnswer.fromChipData(code, "123456", "Insufficient funds", CHIP_DATA);
            assertFalse(code, a.isApproved());
            assertFalse(code, a.isFailed());
            assertEquals(code, a.getResponseCode());
            assertEquals("Insufficient funds", a.getMessage());
        }
    }

    @Test
    public void aDeclineCarriesNoIssuerDataAsBefore() {
        AuthResult a = HostAnswer.fromChipData("51", null, null, CHIP_DATA);
        assertNull(a.getArpc());
        assertNull(a.getIssuerScript());
        assertEquals("Declined", a.getMessage());
    }

    @Test
    public void noChipDataMeansNoIssuerData() {
        AuthResult a = HostAnswer.fromChipData("00", "123456", null, null);
        assertTrue(a.isApproved());
        assertNull(a.getArpc());
        assertNull(a.getIssuerScript());
    }

    /** Inherited from :network's reader: a length above 127 bytes is not read (and ends the search). */
    @Test
    public void aTagLongerThan127BytesIsNotFound() {
        StringBuilder longScript = new StringBuilder("7281C8");
        for (int i = 0; i < 200; i++) {
            longScript.append("00");
        }
        AuthResult a = HostAnswer.fromChipData("00", "1", null, longScript + "91021122");
        assertNull(a.getIssuerScript());
        assertNull(a.getArpc());
    }
}
