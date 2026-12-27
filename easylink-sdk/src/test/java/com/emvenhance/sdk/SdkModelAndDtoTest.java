package com.emvenhance.sdk;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.emvenhance.core.card.EntryMode;
import com.emvenhance.core.emv.EmvTransResult;
import com.emvenhance.core.emv.PinEnterMode;
import com.emvenhance.sdk.dto.BaseResponse;
import com.emvenhance.sdk.dto.CompleteTransRequest;
import com.emvenhance.sdk.dto.TransRequest;
import com.emvenhance.sdk.dto.TransResponse;
import com.emvenhance.sdk.dto.UpdateParameterReport;
import com.emvenhance.sdk.model.CardType;
import com.emvenhance.sdk.model.PinBlockEncryptType;
import com.emvenhance.sdk.model.ResultCode;
import java.util.Locale;
import org.junit.Test;

public class SdkModelAndDtoTest {

    @Test
    public void entryModeBitmaskExcludesManualForAllCardReaders() {
        byte readers = EntryMode.allCardReaders();
        assertTrue(EntryMode.MAG.isEnabledIn(readers));
        assertTrue(EntryMode.INSERT.isEnabledIn(readers));
        assertTrue(EntryMode.CLSS.isEnabledIn(readers));
        assertFalse(EntryMode.KEY_ENTRY.isEnabledIn(readers));
    }

    @Test
    public void pinEnterModeIndicesMatchAcceptanceHostCvmCodes() {
        assertEquals((byte) 0, PinEnterMode.NO_CVM.getIndex());
        assertEquals((byte) 1, PinEnterMode.SIGNATURE.getIndex());
        assertEquals((byte) 2, PinEnterMode.ONLINE.getIndex());
        assertEquals((byte) 3, PinEnterMode.OFFLINE.getIndex());
        assertEquals((byte) 4, PinEnterMode.CUSTOMER_DEVICE.getIndex());
        assertEquals((byte) -1, PinEnterMode.UNRECOGNIZED_CVM.getIndex());

        for (PinEnterMode mode : PinEnterMode.values()) {
            assertEquals(mode, PinEnterMode.fromIndex(mode.getIndex()));
        }
        assertEquals(PinEnterMode.UNRECOGNIZED_CVM, PinEnterMode.fromIndex((byte) 99));
    }

    @Test
    public void cardTypeRoundTripsIncludingFallback() {
        for (CardType type : CardType.values()) {
            assertEquals(type, CardType.fromId(type.getId()));
        }
        assertEquals(CardType.UNKNOWN, CardType.fromId((byte) 42));
    }

    @Test
    public void transRequestDefaultsAndDefensiveTagListCopy() {
        TransRequest request = new TransRequest();
        assertEquals(EntryMode.allCardReaders(), request.getEntryMode());
        assertEquals(PinBlockEncryptType.AES, request.getPinBlockEncryptType());
        assertEquals(EmvSdkConstants.DEFAULT_KEY_INDEX, request.getKeyIndex());

        request.setCurrency(new Locale("en", "EG"));
        assertEquals("en", request.getCurrencyLanguage());
        assertEquals("EG", request.getCurrencyCountry());
        assertEquals(new Locale("en", "EG"), request.getCurrency());

        request.setCurrency(null);
        assertNull(request.getCurrency());

        int[] tags = new int[] {0x5F2A, 0x9F26};
        request.setTagList(tags);
        tags[0] = 0x0000;
        assertArrayEquals(new int[] {0x5F2A, 0x9F26}, request.getTagList());
    }

    /**
     * Card acceptance's call, as it is written there:
     * {@code setPinBlocEncryptType(TransRequest.EPinBlockEncryptType.AES)} sets the same value as
     * {@code setPinBlockEncryptType}. Mutation check: let the alias map AES to DES, or not store
     * the value, and this fails.
     */
    @Test
    public void easyLinkPinBlockTypeAliasSetsTheSameValue() {
        TransRequest request = new TransRequest();
        request.setPinBlocEncryptType(TransRequest.EPinBlockEncryptType.DES);
        assertEquals(PinBlockEncryptType.DES, request.getPinBlockEncryptType());
        request.setPinBlocEncryptType(TransRequest.EPinBlockEncryptType.AES);
        assertEquals(PinBlockEncryptType.AES, request.getPinBlockEncryptType());
        request.setKeyIndex((byte) 0x04);
        assertEquals(EmvSdkConstants.RKI_TPK_KEY_INDEX, request.getKeyIndex());
    }

    @Test
    public void baseResponseSuccessMatchesZeroResultCode() {
        assertTrue(BaseResponse.success("OK").isSuccess());
        assertEquals(ResultCode.SUCCESS, BaseResponse.success("OK").getResultCode());
        assertFalse(BaseResponse.failure(ResultCode.TERMINAL_BUSY, "Busy").isSuccess());
    }

    @Test
    public void transResponseAndCompleteTransRequestCarryAcceptanceFields() {
        TransResponse response = new TransResponse();
        response.setResultCode(ResultCode.SUCCESS);
        response.setCardType(CardType.INSERT);
        response.setPinEnterMode(PinEnterMode.ONLINE);
        response.setEmvResult(EmvTransResult.EMV_ONLINE_REQUEST);
        response.setHasPin(true);
        assertTrue(response.isSuccess());
        assertEquals(CardType.INSERT, response.getCardType());
        assertEquals(PinEnterMode.ONLINE, response.getPinEnterMode());
        assertEquals(EmvTransResult.EMV_ONLINE_REQUEST, response.getEmvResult());

        CompleteTransRequest complete = new CompleteTransRequest();
        complete.setOnlineAuthResult(CompleteTransRequest.ONLINE_AUTH_APPROVED);
        complete.setResponseCode("00");
        complete.setIssuerAuthData("910A11223344556677880000");
        complete.setIssuerScript71("7101AA");
        complete.setIssuerScript72("7201BB");
        assertEquals("00", complete.getOnlineAuthResult());
        assertEquals("7101AA", complete.getIssuerScript71());
        assertEquals("7201BB", complete.getIssuerScript72());

        UpdateParameterReport report = new UpdateParameterReport(ResultCode.SUCCESS, "Applied");
        report.addFileFailureReport(new UpdateParameterReport.FileReport("a.clss", "1", "err"));
        assertEquals(1, report.getFileFailureReportList().size());
    }
}
