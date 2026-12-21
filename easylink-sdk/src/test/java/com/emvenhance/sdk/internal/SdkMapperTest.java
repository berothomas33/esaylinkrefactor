package com.emvenhance.sdk.internal;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.emvenhance.core.card.EntryMethod;
import com.emvenhance.core.card.EntryMode;
import com.emvenhance.core.emv.EmvTransResult;
import com.emvenhance.core.emv.EmvTransactionResult;
import com.emvenhance.core.emv.PinEnterMode;
import com.emvenhance.core.host.AuthResult;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.sdk.EmvSdkConstants;
import com.emvenhance.sdk.dto.CompleteTransRequest;
import com.emvenhance.sdk.dto.TransRequest;
import com.emvenhance.sdk.dto.TransResponse;
import com.emvenhance.sdk.model.CardType;
import com.emvenhance.sdk.model.PinBlockEncryptType;
import com.emvenhance.sdk.model.ResultCode;
import java.util.Locale;
import org.junit.Test;

public class SdkMapperTest {

    @Test
    public void mapsTransRequestToTransactionConfig() {
        TransRequest req = new TransRequest();
        req.setAmount("25050");
        req.setProcessingCode(EmvSdkConstants.PROC_CODE_SALE);
        req.setEntryMode(EntryMode.CLSS.mode);
        req.setKeyIndex((byte) 0x04);
        req.setPinBlockEncryptType(PinBlockEncryptType.AES);
        req.setCurrency(new Locale("en", "EG"));
        req.setTagList(new int[] {0x5F2A, 0x9F26});

        TransactionConfig config = SdkMapper.toTransactionConfig(req);
        assertEquals(25050L, config.getAmountMinor());
        assertEquals(TransactionType.SALE, config.getType());
        assertTrue(config.isContactless());
        assertFalse(config.allowsChip());
        assertEquals(Byte.valueOf((byte) 0x04), config.getPinKeyIndex());
        assertTrue(config.isUseAesPinBlock());
        assertEquals("en", config.getCurrencyLanguage());
        assertEquals("EG", config.getCurrencyCountry());
        assertArrayEquals(new int[] {0x5F2A, 0x9F26}, config.getTagList());
    }

    @Test
    public void refusesASingleTapPinInATransactionOfItsOwn() {
        TransRequest req = new TransRequest();
        req.setAmount("100");
        req.setProcessingCode(" 030000");
        try {
            SdkMapper.toTransactionConfig(req);
            fail("\"03\" must be refused, not mapped to a sale that searches for a card");
        } catch (SdkMapper.InvalidAmountException e) {
            fail("\"03\" is refused as a request, not as an amount");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("03"));
        }
    }

    @Test
    public void saleRefundAndCashInAreNotRefused() {
        for (String code : new String[] {null, "000000", "200000", "090000", "010000"}) {
            TransRequest req = new TransRequest();
            req.setAmount("100");
            req.setProcessingCode(code);
            assertNotNull(SdkMapper.toTransactionConfig(req));
        }
        assertFalse(SdkMapper.isSingleTap(null));
        assertTrue(SdkMapper.isSingleTap(" 030000"));
    }

    @Test(expected = SdkMapper.InvalidAmountException.class)
    public void rejectsEmptyAmount() {
        TransRequest req = new TransRequest();
        req.setAmount("");
        SdkMapper.toTransactionConfig(req);
    }

    @Test
    public void mapsEmvTransactionResultIncludingFallbackAndPinEnterMode() {
        EmvTransactionResult emv = new EmvTransactionResult.Builder()
                .pan("5123456789012345")
                .maskedPan("512345******2345")
                .track1("%B5123456789012345^DOE/JOHN^2812?")
                .track2("5123456789012345=2812101")
                .expDate("2812")
                .cardSerialNo("01")
                .chipData("9F26020102")
                .pinBlock("AABBCCDD")
                .hasPin(true)
                .pinEnterMode(PinEnterMode.ONLINE)
                .fallback(true)
                .emvResult(EmvTransResult.EMV_ONLINE_REQUEST)
                .entryMethod(EntryMethod.MAGNETIC)
                .issuerName("Mastercard")
                .build();
        TransactionConfig sent = new TransactionConfig(TransactionType.SALE, 1000L, EntryMethod.ANY)
                .withIccData("9F26020102")
                .withEmvResult(emv);

        TransResponse response = SdkMapper.toTransResponse(sent);
        assertEquals(ResultCode.SUCCESS, response.getResultCode());
        assertEquals(CardType.FALLBACK, response.getCardType());
        assertEquals(PinEnterMode.ONLINE, response.getPinEnterMode());
        assertEquals(EmvTransResult.EMV_ONLINE_REQUEST, response.getEmvResult());
        assertEquals("01", response.getCardSerialNo());
        assertEquals("AABBCCDD", response.getPinBlock());
        assertEquals("Mastercard", response.getIssuerName());
    }

    @Test
    public void mapsCompleteTransRequestApprovedDeclinedAndTimeout() {
        CompleteTransRequest approved = new CompleteTransRequest();
        approved.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_APPROVED);
        approved.setResponseCode("00");
        approved.setAuthCode("123456");
        approved.setIssuerAuthData("11223344");
        approved.setIssuerScript71("7101AA");
        approved.setIssuerScript72("7201BB");

        AuthResult authApproved = SdkMapper.toAuthResult(approved);
        assertTrue(authApproved.isApproved());
        assertEquals("123456", authApproved.getAuthCode());
        assertEquals("00", authApproved.getResponseCode());
        assertArrayEquals(new byte[] {0x11, 0x22, 0x33, 0x44}, authApproved.getArpc());
        assertArrayEquals(new byte[] {0x71, 0x01, (byte) 0xAA, 0x72, 0x01, (byte) 0xBB},
                authApproved.getIssuerScript());

        CompleteTransRequest declined = new CompleteTransRequest();
        declined.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_DENIED);
        declined.setResponseCode("51");
        AuthResult authDeclined = SdkMapper.toAuthResult(declined);
        assertFalse(authDeclined.isApproved());
        assertFalse(authDeclined.isFailed());
        assertEquals("51", authDeclined.getResponseCode());

        CompleteTransRequest timeout = new CompleteTransRequest();
        timeout.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_FAILED);
        AuthResult authTimeout = SdkMapper.toAuthResult(timeout);
        assertTrue(authTimeout.isFailed());
        assertNotNull(authTimeout.getMessage());
        assertNull(authTimeout.getArpc());
    }

    // ---- completeTransaction read as :network reads its bank's answer (HostAnswer) -------------

    /** The bank's chip data: 91 (ARPC), 8A, 71 and 72 — what :network gets as chipData. */
    private static final String BANK_CHIP_DATA = "91081122334455667788" + "8A023030"
            + "7103AABBCC" + "7202DDEE";

    private static CompleteTransRequest complete(String onlineAuthResult, String responseCode) {
        CompleteTransRequest request = new CompleteTransRequest();
        request.setOnlineAuthResult(onlineAuthResult);
        request.setResponseCode(responseCode);
        request.setAuthCode("123456");
        return request;
    }

    /** Mutation check: stop reading field55 and this fails. */
    @Test
    public void theBanksChipDataInField55AloneGivesTheArpcAndScripts() {
        CompleteTransRequest request = complete(null, "00");
        request.setField55(BANK_CHIP_DATA);

        AuthResult answer = SdkMapper.toAuthResult(request);

        assertTrue(answer.isApproved());
        assertArrayEquals(new byte[] {0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88},
                answer.getArpc());
        assertArrayEquals(new byte[] {(byte) 0xAA, (byte) 0xBB, (byte) 0xCC,
                (byte) 0xDD, (byte) 0xEE}, answer.getIssuerScript());
    }

    @Test
    public void field55WinsOverTheSeparateFields() {
        CompleteTransRequest request = complete(CompleteTransRequest.ONLINE_AUTH_APPROVED, "00");
        request.setField55(BANK_CHIP_DATA);
        request.setIssuerAuthData("99999999");
        request.setIssuerScript71("710199");

        AuthResult answer = SdkMapper.toAuthResult(request);

        assertEquals(0x11, answer.getArpc()[0]);
        assertEquals((byte) 0xAA, answer.getIssuerScript()[0]);
    }

    /** field55 without 91 / 71 / 72 (e.g. the request's own field 55): the separate fields. */
    @Test
    public void eachTagMissingFromField55ComesFromItsSeparateField() {
        CompleteTransRequest request = complete(CompleteTransRequest.ONLINE_AUTH_APPROVED, "00");
        request.setField55("9F2608A1B2C3D4E5F60718" + "9F270180");
        request.setIssuerAuthData("11223344");
        request.setIssuerScript72("7201BB");

        AuthResult answer = SdkMapper.toAuthResult(request);

        assertArrayEquals(new byte[] {0x11, 0x22, 0x33, 0x44}, answer.getArpc());
        assertArrayEquals(new byte[] {0x72, 0x01, (byte) 0xBB}, answer.getIssuerScript());
    }

    /**
     * Whatever the host app writes for "approved" ("0", "00", nothing), the bank's response code
     * decides. Mutation check: decide by onlineAuthResult again and "0" fails.
     */
    @Test
    public void theResponseCodeDecidesNotTheApprovedConstant() {
        for (String approvedFlag : new String[] {"0", "00", "", null}) {
            AuthResult answer = SdkMapper.toAuthResult(complete(approvedFlag, "00"));
            assertTrue("onlineAuthResult=" + approvedFlag, answer.isApproved());
            assertEquals("00", answer.getResponseCode());
        }
        AuthResult declined = SdkMapper.toAuthResult(
                complete(CompleteTransRequest.ONLINE_AUTH_APPROVED, "51"));
        assertFalse(declined.isApproved());
        assertFalse(declined.isFailed());
        assertEquals("51", declined.getResponseCode());
    }

    /**
     * "3" is the bank asking for the PIN (Single Tap), whatever the code. Mutation check: drop the
     * PIN_REQUIRED case and "3" with "00" reads as an approval.
     */
    @Test
    public void pinRequiredIsNeitherAnApprovalNorADecline() {
        AuthResult answer = SdkMapper.toAuthResult(
                complete(CompleteTransRequest.ONLINE_AUTH_PIN_REQUIRED, "65"));
        assertTrue(answer.isPinRequired());
        assertFalse(answer.isApproved());
        assertFalse(answer.isFailed());
        assertEquals("65", answer.getResponseCode());

        AuthResult withZero = SdkMapper.toAuthResult(
                complete(CompleteTransRequest.ONLINE_AUTH_PIN_REQUIRED, "00"));
        assertTrue(withZero.isPinRequired());
        assertFalse(withZero.isApproved());

        for (String other : new String[] {"00", "1", "2", null}) {
            assertFalse("onlineAuthResult=" + other,
                    SdkMapper.toAuthResult(complete(other, "00")).isPinRequired());
        }
    }

    /** Mutation check: drop the DENIED case and "00" reads as an approval. */
    @Test
    public void deniedIsNeverAnApproval() {
        AuthResult withZero = SdkMapper.toAuthResult(
                complete(CompleteTransRequest.ONLINE_AUTH_DENIED, "00"));
        assertFalse(withZero.isApproved());
        assertFalse(withZero.isFailed());

        AuthResult noCode = SdkMapper.toAuthResult(
                complete(CompleteTransRequest.ONLINE_AUTH_DENIED, null));
        assertFalse(noCode.isApproved());
        assertEquals("05", noCode.getResponseCode());
    }

    @Test
    public void approvedWithNoResponseCodeIsAnApproval() {
        AuthResult answer = SdkMapper.toAuthResult(
                complete(CompleteTransRequest.ONLINE_AUTH_APPROVED, null));
        assertTrue(answer.isApproved());
        assertEquals("00", answer.getResponseCode());
    }

    /** No result and no code: the bank's answer is not usable, as :network reads it. */
    @Test
    public void nothingAtAllIsFailed() {
        assertTrue(SdkMapper.toAuthResult(complete(null, null)).isFailed());
        assertTrue(SdkMapper.toAuthResult(complete("", "  ")).isFailed());
    }

    @Test
    public void aCodeThatIsNotANumberIsADeclineWithThatCode() {
        AuthResult answer = SdkMapper.toAuthResult(complete(null, "Z3"));
        assertFalse(answer.isApproved());
        assertFalse(answer.isFailed());
        assertEquals("Z3", answer.getResponseCode());
    }

    @Test
    public void aDeclineKeepsTheCodeAsSentAndCarriesNoIssuerData() {
        CompleteTransRequest request = complete(null, "05");
        request.setField55(BANK_CHIP_DATA);

        AuthResult answer = SdkMapper.toAuthResult(request);

        assertEquals("05", answer.getResponseCode());
        assertEquals("Declined by host (05)", answer.getMessage());
        assertNull(answer.getArpc());
        assertNull(answer.getIssuerScript());
    }
}
