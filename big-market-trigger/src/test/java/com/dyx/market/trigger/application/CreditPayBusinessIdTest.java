package com.dyx.market.trigger.application;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

public class CreditPayBusinessIdTest {
    @Test public void existingAndExactLimitSourcesRemainByteForByteUnchanged() {
        assertEquals("xiaofuge_9011_original-request", CreditPayExchangeApplicationService.buildOutBusinessNo("xiaofuge", 9011L, "original-request"));
        String user = "u".repeat(32), request = "r".repeat(21);
        String original = user + "_900000001_" + request;
        assertEquals(64, original.length());
        assertEquals(original, CreditPayExchangeApplicationService.buildOutBusinessNo(user, 900000001L, request));
    }
    @Test public void canonicalUserAndLongestRequestFitQuotaSourceWithoutLosingIdentity() {
        String user = "u".repeat(32), request = "r".repeat(64);
        String first = CreditPayExchangeApplicationService.buildOutBusinessNo(user, 900000001L, request);
        assertTrue(first.length() <= 64);
        assertEquals(first, CreditPayExchangeApplicationService.buildOutBusinessNo(user, 900000001L, request));
        assertNotEquals(first, CreditPayExchangeApplicationService.buildOutBusinessNo(user, 900000002L, request));
        assertNotEquals(first, CreditPayExchangeApplicationService.buildOutBusinessNo("v".repeat(32), 900000001L, request));
        assertNotEquals(first, CreditPayExchangeApplicationService.buildOutBusinessNo(user, 900000001L, request.substring(0,63) + "s"));
    }
}
