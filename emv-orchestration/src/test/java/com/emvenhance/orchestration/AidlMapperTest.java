package com.emvenhance.orchestration;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.emvenhance.core.card.EntryMethod;
import com.emvenhance.core.emv.EmvTransactionResult;
import com.emvenhance.core.host.AuthResult;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionType;
import com.emvenhance.sdk.EmvSdkConstants;
import com.emvenhance.sdk.dto.CompleteTransRequest;
import com.emvenhance.sdk.dto.TransRequest;
import com.emvenhance.sdk.dto.TransResponse;
import com.emvenhance.sdk.model.CardType;
import com.emvenhance.sdk.model.EmvTransResult;
import com.emvenhance.sdk.model.EntryMode;
import com.emvenhance.sdk.model.PinBlockEncryptType;
import com.emvenhance.sdk.model.PinEnterMode;
import com.emvenhance.sdk.model.ResultCode;
import java.util.Locale;
import org.junit.Test;

public class AidlMapperTest {

    @Test
    public void mapsTransRequestToTransactionConfig() {
        TransRequest req = new TransRequest();
        req.setAmount("25050");
        req.setProcessingCode(EmvSdkConstants.PROC_CODE_SINGLE_TAP_PIN);
        req.setEntryMode(EntryMode.CLSS.mode);
        req.setKeyIndex((byte) 0x04);
        req.setPinBlockEncryptType(PinBlockEncryptType.AES);
        req.setCurrency(new Locale("en", "EG"));
        req.setTagList(new int[] {0x5F2A, 0x9F26});

        TransactionConfig config = AidlMapper.toTransactionConfig(req);
        assertEquals(25050L, config.getAmountMinor());
        assertEquals(TransactionType.SINGLE_TAP_PIN, config.getType());
        assertTrue(config.isContactless());
        assertFalse(config.allowsChip());
        assertEquals(Byte.valueOf((byte) 0x04), config.getPinKeyIndex());
        assertTrue(config.isUseAesPinBlock());
        assertEquals("en", config.getCurrencyLanguage());
        assertEquals("EG", config.getCurrencyCountry());
        assertArrayEquals(new int[] {0x5F2A, 0x9F26}, config.getTagList());
    }

    @Test(expected = AidlMapper.InvalidAmountException.class)
    public void rejectsEmptyAmount() {
        TransRequest req = new TransRequest();
        req.setAmount("");
        AidlMapper.toTransactionConfig(req);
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
                .pinEnterMode(EmvTransactionResult.CVM_ONLINE_PIN)
                .fallback(true)
                .emvOutcome(EmvTransactionResult.EmvOutcome.EMV_ONLINE_REQUEST)
                .entryMethod(EntryMethod.MAGNETIC)
                .issuerName("Mastercard")
                .build();
        TransactionConfig sent = new TransactionConfig(TransactionType.SALE, 1000L, EntryMethod.ANY)
                .withIccData("9F26020102")
                .withEmvResult(emv);

        TransResponse response = AidlMapper.toTransResponse(sent);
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

        AuthResult authApproved = AidlMapper.toAuthResult(approved);
        assertTrue(authApproved.isApproved());
        assertEquals("123456", authApproved.getAuthCode());
        assertEquals("00", authApproved.getResponseCode());
        assertArrayEquals(new byte[] {0x11, 0x22, 0x33, 0x44}, authApproved.getArpc());
        assertArrayEquals(new byte[] {0x71, 0x01, (byte) 0xAA, 0x72, 0x01, (byte) 0xBB},
                authApproved.getIssuerScript());

        CompleteTransRequest declined = new CompleteTransRequest();
        declined.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_DENIED);
        declined.setResponseCode("51");
        AuthResult authDeclined = AidlMapper.toAuthResult(declined);
        assertFalse(authDeclined.isApproved());
        assertFalse(authDeclined.isFailed());
        assertEquals("51", authDeclined.getResponseCode());

        CompleteTransRequest timeout = new CompleteTransRequest();
        timeout.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_FAILED);
        AuthResult authTimeout = AidlMapper.toAuthResult(timeout);
        assertTrue(authTimeout.isFailed());
        assertNotNull(authTimeout.getMessage());
        assertNull(authTimeout.getArpc());
    }
}
