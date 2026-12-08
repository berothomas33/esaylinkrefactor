package com.emvenhance.vendor.pax;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.pax.emvbase.process.enums.CvmResultEnum;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class PaxTerminalTagsTest {

    private static final byte[] VISA_DEBIT = {(byte) 0xA0, 0, 0, 0, 0x03, 0x10, 0x10};

    private static PaxTerminalTags.Context ctx(boolean contactless, CvmResultEnum cvm,
            byte[] time, String serial) {
        return new PaxTerminalTags.Context(null, VISA_DEBIT, contactless, cvm, time, serial);
    }

    @Test
    public void contactlessNoCvmReportsNoCvmRequiredSuccessful() {
        assertArrayEquals(new byte[]{0x1F, 0x00, 0x02}, PaxTerminalTags.resolve(
                PaxTerminalTags.CVM_RESULTS, ctx(true, CvmResultEnum.CVM_NO_CVM, null, null)));
    }

    @Test
    public void contactlessOnlinePinReportsEncipheredPinOnline() {
        assertArrayEquals(new byte[]{0x42, 0x03, 0x00}, PaxTerminalTags.resolve(
                PaxTerminalTags.CVM_RESULTS, ctx(true, CvmResultEnum.CVM_ONLINE_PIN, null, null)));
    }

    @Test
    public void consumerDeviceCvmIsNotInvented() {
        assertNull(PaxTerminalTags.cvmResults(CvmResultEnum.CVM_CONSUMER_DEVICE));
    }

    @Test
    public void contactCvmResultsAreLeftToTheKernel() {
        assertNull(PaxTerminalTags.resolve(PaxTerminalTags.CVM_RESULTS,
                ctx(false, CvmResultEnum.CVM_NO_CVM, null, null)));
    }

    @Test
    public void transactionTimeComesFromThePreProcessTime() {
        byte[] time = {0x17, 0x30, 0x56};
        assertArrayEquals(time, PaxTerminalTags.resolve(PaxTerminalTags.TRANSACTION_TIME,
                ctx(true, null, time, null)));
    }

    @Test
    public void ifdSerialIsTheLastEightCharacters() {
        assertArrayEquals("12345678".getBytes(StandardCharsets.US_ASCII),
                PaxTerminalTags.ifdSerialNumber("A9201912345678"));
        assertArrayEquals("00012345".getBytes(StandardCharsets.US_ASCII),
                PaxTerminalTags.ifdSerialNumber("12345"));
        assertNull(PaxTerminalTags.ifdSerialNumber("  "));
    }

    @Test
    public void terminalConfigTagsWithoutParamsAreMissingNotZeros() {
        PaxTerminalTags.Context c = ctx(true, CvmResultEnum.CVM_NO_CVM, null, null);
        assertNull(PaxTerminalTags.resolve(PaxTerminalTags.TERMINAL_CAPABILITIES, c));
        assertNull(PaxTerminalTags.resolve(PaxTerminalTags.TERMINAL_TYPE, c));
        assertNull(PaxTerminalTags.resolve(PaxTerminalTags.APP_VERSION_NUMBER, c));
    }

    @Test
    public void aidMatchingAllowsPartialSelection() {
        assertTrue(PaxTerminalTags.matches(VISA_DEBIT, VISA_DEBIT));
        assertTrue(PaxTerminalTags.matches(new byte[]{(byte) 0xA0, 0, 0, 0, 0x03},
                VISA_DEBIT));
        assertFalse(PaxTerminalTags.matches(new byte[]{(byte) 0xA0, 0, 0, 0, 0x04},
                VISA_DEBIT));
        assertFalse(PaxTerminalTags.matches(null, VISA_DEBIT));
    }
}
