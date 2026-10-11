package com.dyx.market.chatbot.invocation;

import com.dyx.market.chatbot.provider.AiProviderAdapter;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

public class ModelMeteringTest {
    private static BigDecimal number(String value) { return new BigDecimal(value); }
    private static ModelSnapshot model(String mode) {
        return new ModelSnapshot("model","price-1","deepseek","https://api.deepseek.com","TEST_SECRET","physical-source",mode,
                number("5"),number("10"),number("40"),number("2"),number("0"),"CNY",number("1"),number("4"),number("0.2"),number("0"),
                1000,1100,2000,true,true,"deepseek@1");
    }
    @Test public void cachedInputIsOneMutuallyExclusiveCategoryAndCostIsSeparate() {
        var measured=model("TOKENS").meter(new AiProviderAdapter.Usage(1000L,500L,200L,0L,"deepseek@1"),2000);
        assertNotNull(measured);assertEquals(number("0.028400"),measured.credit());assertEquals(number("0.002840"),measured.cost());
        assertEquals("CNY",measured.currency());assertEquals(number("0.091000"),model("TOKENS").maximumCredit(2000));
    }
    @Test public void missingUsageOrMismatchedProtocolNeverBecomesZeroConsumption() {
        assertNull(model("TOKENS").meter(null,2000));
        assertNull(model("TOKENS").meter(new AiProviderAdapter.Usage(10L,null,0L,0L,"deepseek@1"),2000));
        assertNull(model("TOKENS").meter(new AiProviderAdapter.Usage(10L,5L,0L,0L,"another@1"),2000));
    }
    @Test public void overBoundOrOverlappingCacheUsageNeedsConfirmation() {
        assertNull(model("TOKENS").meter(new AiProviderAdapter.Usage(1101L,1L,0L,0L,"deepseek@1"),2000));
        assertNull(model("TOKENS").meter(new AiProviderAdapter.Usage(10L,2001L,0L,0L,"deepseek@1"),2000));
        assertNull(model("TOKENS").meter(new AiProviderAdapter.Usage(10L,1L,8L,3L,"deepseek@1"),2000));
        assertNull(model("TOKENS").meter(new AiProviderAdapter.Usage(-1L,1L,0L,0L,"deepseek@1"),2000));
    }
    @Test public void fixedUserPriceStillRecordsActualUsageCost() {
        var measured=model("FIXED").meter(new AiProviderAdapter.Usage(1000L,500L,0L,0L,"deepseek@1"),2000);
        assertEquals(number("5.000000"),measured.credit());assertEquals(number("0.003000"),measured.cost());
        assertEquals(number("5.000000"),model("FIXED").maximumCredit(2000));
    }
    @Test public void fractionalUserChargeRoundsUpInsideAcceptedUpperBound() {
        var measured=model("TOKENS").meter(new AiProviderAdapter.Usage(1L,1L,0L,0L,"deepseek@1"),1);
        assertEquals(number("0.000050"),measured.credit());
        assertTrue(measured.credit().compareTo(model("TOKENS").maximumCredit(1))<=0);
    }
}
