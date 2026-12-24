package com.emvenhance.vendor.pax;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import com.emvenhance.core.host.AuthResult;
import com.pax.emvbase.process.entity.EOnlineResult;
import com.pax.emvbase.process.entity.IssuerRspData;
import com.pax.emvbase.process.entity.OnlineResultWrapper;
import com.pax.emvbase.process.enums.TransResultEnum;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

/** What the card is given for its 2nd GENERATE AC, for each kind of bank answer. Test values only. */
public class PaxHostAnswerTest {

    private static final byte[] NONE = new byte[0];
    private static final byte[] ARPC = {0x11, 0x22, 0x33, 0x44};
    private static final byte[] SCRIPT = {(byte) 0x9F, 0x18, 0x04, 0x00, 0x00, 0x00, 0x01};

    @Test
    public void noAnswerAndAFailureGiveTheCardFailedAndNothingElse() {
        for (AuthResult auth : new AuthResult[] {
                null, AuthResult.failed("timed out"), AuthResult.notSent("not sent")}) {
            OnlineResultWrapper online = PaxHostAnswer.toOnlineResult(auth);
            assertOutcome(online, EOnlineResult.FAILED, TransResultEnum.RESULT_ONLINE_FAILED);
            assertFields(online.getIssuerRspData(), NONE, NONE, NONE, NONE);
        }
    }

    @Test
    public void aDeclineGivesTheCardItsResponseCodeOnly() {
        OnlineResultWrapper online = PaxHostAnswer.toOnlineResult(AuthResult.declined("05", "Declined"));
        assertOutcome(online, EOnlineResult.DENIAL, TransResultEnum.RESULT_ONLINE_DENIED);
        assertFields(online.getIssuerRspData(), ascii("05"), NONE, NONE, NONE);

        online = PaxHostAnswer.toOnlineResult(AuthResult.declined(null, "Declined"));
        assertOutcome(online, EOnlineResult.DENIAL, TransResultEnum.RESULT_ONLINE_DENIED);
        assertFields(online.getIssuerRspData(), NONE, NONE, NONE, NONE);
    }

    @Test
    public void pinRequiredReachingTheCardIsADenial() {
        // Only contactless reads "PIN required" as Single Tap; the chip card gets a denial.
        OnlineResultWrapper online = PaxHostAnswer.toOnlineResult(AuthResult.pinRequired("90", "PIN"));
        assertOutcome(online, EOnlineResult.DENIAL, TransResultEnum.RESULT_ONLINE_DENIED);
        assertFields(online.getIssuerRspData(), ascii("90"), NONE, NONE, NONE);
    }

    @Test
    public void anApprovalGivesTheCardTheCodesTheArpcAndTheScripts() {
        OnlineResultWrapper online = PaxHostAnswer.toOnlineResult(
                AuthResult.approved("A1B2C3", "00", ARPC, SCRIPT));
        assertOutcome(online, EOnlineResult.APPROVE, TransResultEnum.RESULT_ONLINE_APPROVED);
        assertFields(online.getIssuerRspData(), ascii("00"), ascii("A1B2C3"), ARPC, SCRIPT);
    }

    @Test
    public void anApprovalWithoutArpcOrScriptsLeavesThemEmpty() {
        OnlineResultWrapper online = PaxHostAnswer.toOnlineResult(
                AuthResult.approved(null, null, null, null));
        assertOutcome(online, EOnlineResult.APPROVE, TransResultEnum.RESULT_ONLINE_APPROVED);
        assertFields(online.getIssuerRspData(), NONE, NONE, NONE, NONE);

        online = PaxHostAnswer.toOnlineResult(AuthResult.handedToHost("handed to the host app"));
        assertOutcome(online, EOnlineResult.APPROVE, TransResultEnum.RESULT_ONLINE_APPROVED);
        assertFields(online.getIssuerRspData(), ascii("00"), NONE, NONE, NONE);
    }

    private static void assertOutcome(OnlineResultWrapper online, EOnlineResult result,
            TransResultEnum outcome) {
        assertEquals(result.getResultCode(), online.getResultCode());
        assertEquals(outcome, online.getTransResultEnum());
        assertEquals(result.getEmvOnlineResult(), online.getIssuerRspData().getOnlineResult());
    }

    private static void assertFields(IssuerRspData rsp, byte[] respCode, byte[] authCode,
            byte[] arpc, byte[] script) {
        assertArrayEquals("respCode", respCode, rsp.getRespCode());
        assertArrayEquals("authCode", authCode, rsp.getAuthCode());
        assertArrayEquals("ARPC", arpc, rsp.getAuthData());
        assertArrayEquals("script", script, rsp.getScript());
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
