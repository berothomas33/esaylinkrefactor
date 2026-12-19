package com.emvenhance.core.host;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AuthResultTest {

    @Test
    public void handedToHostIsApprovedForTheKernelButIsNotABankAnswer() {
        AuthResult handed = AuthResult.handedToHost("handed over");

        assertTrue(handed.isApproved());
        assertTrue(handed.isHandedToHost());
        assertFalse(handed.isFailed());
        assertFalse(handed.isNotSent());
        assertFalse(handed.isPinRequired());
        assertEquals("00", handed.getResponseCode());
        assertEquals("", handed.getAuthCode());
        assertEquals("handed over", handed.getMessage());
        assertNull(handed.getArpc());
        assertNull(handed.getIssuerScript());
    }

    @Test
    public void noOtherAnswerIsHandedToHost() {
        assertFalse(AuthResult.approved("A1", "00", null, null).isHandedToHost());
        assertFalse(AuthResult.declined("05", "declined").isHandedToHost());
        assertFalse(AuthResult.failed("failed").isHandedToHost());
        assertFalse(AuthResult.notSent("not sent").isHandedToHost());
        assertFalse(AuthResult.pinRequired("65", "pin").isHandedToHost());
    }
}
