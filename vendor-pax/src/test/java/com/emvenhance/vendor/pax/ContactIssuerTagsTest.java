package com.emvenhance.vendor.pax;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import com.emvenhance.core.host.AuthResult;
import com.pax.emvbase.process.entity.IssuerRspData;
import com.pax.emvlib.dpas.contact.ContactProcess;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;

/**
 * What the chip card gets for its 2nd GENERATE AC: the bank's answer (PaxHostAnswer) written as
 * the tags of its CDOL2 (ContactProcess.setIssuerResponseTags). On a device a Visa card read the
 * ARC "Z1" there and declined a sale the bank approved, because 8A was never written. Mutation
 * check: drop the 8A write in setIssuerResponseTags and the two tests that expect 8A fail.
 * Test values only.
 */
public class ContactIssuerTagsTest {

    private static final int ARC = 0x8A;
    private static final int AUTH_CODE = 0x89;
    private static final int ISSUER_AUTH_DATA = 0x91;
    private static final byte[] ARPC = {0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88};

    /** ContactProcess with the kernel call replaced by a record of the tags it would write. */
    private static final class RecordingContact extends ContactProcess {
        final Map<Integer, byte[]> tags = new LinkedHashMap<>();

        @Override
        public void setTlv(int tag, byte[] value) {
            tags.put(tag, value);
        }

        Map<Integer, byte[]> write(AuthResult auth) {
            IssuerRspData rsp = PaxHostAnswer.toOnlineResult(auth).getIssuerRspData();
            setIssuerResponseTags(rsp);
            return tags;
        }
    }

    @Test
    public void anApprovalGivesTheCardArc00TheAuthCodeAndTheArpc() {
        Map<Integer, byte[]> tags = new RecordingContact()
                .write(AuthResult.approved("A1B2C3", "00", ARPC, null));
        assertArrayEquals("8A", ascii("00"), tags.get(ARC));
        assertArrayEquals("89", ascii("A1B2C3"), tags.get(AUTH_CODE));
        assertArrayEquals("91", ARPC, tags.get(ISSUER_AUTH_DATA));
    }

    @Test
    public void aDeclineGivesTheCardItsResponseCodeOnly() {
        Map<Integer, byte[]> tags = new RecordingContact().write(AuthResult.declined("05", "Declined"));
        assertArrayEquals("8A", ascii("05"), tags.get(ARC));
        assertEquals(1, tags.size());
    }

    @Test
    public void noAnswerWritesNothingSoTheKernelKeepsItsOwnCode() {
        Map<Integer, byte[]> tags = new RecordingContact().write(AuthResult.failed("timed out"));
        assertFalse("8A", tags.containsKey(ARC));
        assertEquals(0, tags.size());
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
