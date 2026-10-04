package com.dyx.market.chatbot.application;

import com.dyx.market.chatbot.ChatbotController;
import com.dyx.market.chatbot.client.MarketCreditGatewayClient;
import com.dyx.market.chatbot.billing.ChatInvocationRepository;
import com.dyx.market.management.config.PlatformConfigService;
import com.dyx.market.trigger.api.dto.ChatbotPricingResponseDTO;
import com.alibaba.fastjson.JSON;
import org.junit.Test;
import org.junit.Before;
import com.dyx.market.chatbot.provider.DeepSeekProviderAdapter;
import org.springframework.web.reactive.function.client.WebClient;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

@RunWith(MockitoJUnitRunner.class)
public class ChatbotPricingTest {
    @Mock private PlatformConfigService configService;
    @Mock private MarketCreditGatewayClient creditClient;
    @Mock private ChatInvocationRepository invocationRepository;
    @InjectMocks private ChatbotApplicationService service;

    @Before public void adapter() { ReflectionTestUtils.setField(service,"aiProviderAdapter",new DeepSeekProviderAdapter(mock(WebClient.class),"api.deepseek.com",30)); }

    @Test
    public void localAndUnconfiguredRemoteRepliesAreFree() {
        when(configService.snapshotValues("chatbot")).thenReturn(Map.of("provider", "local", "costPerAsk", "50"));
        assertEquals(BigDecimal.ZERO, service.pricing().getQuotedCredit());
        assertEquals("local", service.pricing().getReplyMode());
        assertTrue(service.pricing().isAvailable());
        when(configService.snapshotValues("chatbot")).thenReturn(Map.of("provider", "deepseek", "apiKey", " ", "costPerAsk", "50"));
        assertEquals(BigDecimal.ZERO, service.pricing().getQuotedCredit());
        assertEquals("local", service.pricing().getReplyMode());
        verifyNoInteractions(creditClient, invocationRepository);
    }

    @Test
    public void remoteQuoteReadsCurrentSnapshotAndContainsNoSecrets() {
        ReflectionTestUtils.setField(service, "durableBillingEnabled", true);
        when(configService.snapshotValues("chatbot")).thenReturn(Map.of("provider", "deepseek", "apiKey", "secret-fixture-key",
                "baseUrl", "https://api.deepseek.com", "model", "deepseek-chat", "costPerAsk", "7"));
        ChatbotController controller = new ChatbotController();
        ReflectionTestUtils.setField(controller, "chatbotApplicationService", service);
        var response = controller.pricing();
        assertEquals("0000", response.getCode());
        ChatbotPricingResponseDTO quote = response.getData();
        assertEquals(BigDecimal.valueOf(7), quote.getQuotedCredit());
        assertEquals("remote", quote.getReplyMode());
        assertEquals("deepseek-chat", quote.getModel());
        assertEquals("fixed", quote.getPriceMode());
        assertTrue(quote.isAvailable());
        assertFalse(JSON.toJSONString(response).contains("secret-fixture-key"));
        assertFalse(JSON.toJSONString(response).contains("https://api.deepseek.com"));
        verifyNoInteractions(creditClient, invocationRepository);
    }

    @Test
    public void paidQuoteIsUnavailableUntilDurableBillingEnabled() {
        when(configService.snapshotValues("chatbot")).thenReturn(Map.of("provider", "deepseek", "apiKey", "fixture", "costPerAsk", "7"));
        assertFalse(service.pricing().isAvailable());
        ReflectionTestUtils.setField(service, "durableBillingEnabled", true);
        assertTrue(service.pricing().isAvailable());
        when(configService.snapshotValues("chatbot")).thenReturn(Map.of("enabled", "false"));
        assertFalse(service.pricing().isAvailable());
        verifyNoInteractions(creditClient, invocationRepository);
    }

    @Test
    public void unsafeRemoteConfigIsUnavailableWithoutLeakingItsAddress() {
        ReflectionTestUtils.setField(service, "durableBillingEnabled", true);
        when(configService.snapshotValues("chatbot")).thenReturn(
                Map.of("provider", "deepseek", "apiKey", "fixture", "baseUrl", "http://api.deepseek.com", "costPerAsk", "7"),
                Map.of("provider", "deepseek", "apiKey", "fixture", "baseUrl", "https://private-fixture.invalid", "costPerAsk", "7"));
        assertFalse(service.pricing().isAvailable());
        ChatbotPricingResponseDTO quote = service.pricing();
        assertFalse(quote.isAvailable());
        assertEquals(BigDecimal.valueOf(7), quote.getQuotedCredit());
        assertFalse(JSON.toJSONString(quote).contains("private-fixture"));
        verifyNoInteractions(creditClient, invocationRepository);
    }

    @Test
    public void quoteNormalizationMatchesAskRulesAfterConfigChanges() {
        when(configService.snapshotValues("chatbot")).thenReturn(
                Map.of("provider", "deepseek", "apiKey", "fixture", "costPerAsk", "-3"),
                Map.of("provider", "deepseek", "apiKey", "fixture", "costPerAsk", "invalid"),
                Map.of("provider", "deepseek", "apiKey", "fixture", "costPerAsk", "9"));
        assertEquals(BigDecimal.ZERO, service.pricing().getQuotedCredit());
        assertEquals(BigDecimal.ZERO, service.pricing().getQuotedCredit());
        assertEquals(BigDecimal.valueOf(9), service.pricing().getQuotedCredit());
        verifyNoInteractions(creditClient, invocationRepository);
    }
}
