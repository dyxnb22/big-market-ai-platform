package com.dyx.market.chatbot.application;

import com.dyx.market.chatbot.billing.ChatInvocation;
import com.dyx.market.chatbot.billing.ChatInvocationRepository;
import com.dyx.market.chatbot.billing.ChatUsageBillService;
import com.dyx.market.chatbot.client.MarketCreditGatewayClient;
import com.dyx.market.chatbot.support.ChatTokenUserSupport;
import com.dyx.market.domain.auth.service.AuthService;
import com.dyx.market.domain.auth.service.AuthSession;
import com.dyx.market.domain.auth.service.AuthSessionPolicy;
import com.dyx.market.infrastructure.adapter.repository.ChatCreditSessionSupport;
import com.dyx.market.infrastructure.adapter.repository.ChatRequestIdempotencySupport;
import com.dyx.market.management.config.PlatformConfigService;
import com.dyx.market.trigger.api.dto.ChatbotAskRequestDTO;
import com.dyx.market.types.exception.AppException;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.test.util.ReflectionTestUtils;
import com.dyx.market.chatbot.provider.AiProviderAdapter;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class ChatIdentityGateTest {
    @Mock private PlatformConfigService config;
    @Mock private MarketCreditGatewayClient credit;
    @Mock private ChatCreditSessionSupport sessions;
    @Mock private ChatRequestIdempotencySupport cache;
    @Mock private ChatInvocationRepository invocations;
    @Mock private ChatTokenUserSupport tokenSupport;
    @Mock private AiProviderAdapter remote;
    @InjectMocks private ChatbotApplicationService chatbot;

    @Test public void aStaleTokenCannotBecomeAnAnonymousFreeCall() {
        when(config.snapshotValues("chatbot")).thenReturn(Map.of("provider","local"));
        when(tokenSupport.resolveUserId("expired-fixture")).thenReturn(null);
        AppException denied=assertThrows(AppException.class,()->chatbot.ask(request(),"expired-fixture"));
        assertEquals("0009",denied.getCode());
        verifyNoInteractions(credit,invocations,cache,remote);
    }

    @Test public void disabledChatbotDoesNotBypassAccountValidationOrReplayResults() {
        when(config.snapshotValues("chatbot")).thenReturn(Map.of("enabled","false"));
        when(tokenSupport.resolveUserId("expired-fixture")).thenReturn(null);
        AppException denied=assertThrows(AppException.class,()->chatbot.ask(request(),"expired-fixture"));
        assertEquals("0009",denied.getCode());
        verifyNoInteractions(credit,invocations,cache,remote);
    }

    @Test public void billsAndSavedAnswersAlsoRequireTheCurrentSession() {
        when(tokenSupport.resolveUserId("expired-fixture")).thenReturn(null);
        var bills=new ChatUsageBillService(invocations,tokenSupport);
        assertEquals("0009",assertThrows(AppException.class,()->bills.list("expired-fixture",20,null)).getCode());
        assertEquals("0009",assertThrows(AppException.class,()->bills.result("expired-fixture","original")).getCode());
        verifyNoInteractions(invocations);
    }

    @Test public void chatbotUsesTheSameVersionedJwtPolicyAsOtherServices() {
        var enabled=new AtomicBoolean(true);
        var auth=new AuthService("chat-identity-jwt-fixture-at-least-32-bytes");
        ReflectionTestUtils.setField(auth,"sessionCheckEnabled",true);
        ReflectionTestUtils.setField(auth,"sessionPolicy",(AuthSessionPolicy)id->Optional.of(new AuthSession(
                id,"alias",enabled.get()?"active":"disabled",Set.of("USER"),enabled.get()?1:2,true)));
        var support=new ChatTokenUserSupport();
        ReflectionTestUtils.setField(support,"authService",auth);
        String token=auth.createToken("original-user");
        assertEquals("original-user",support.resolveUserId("Bearer "+token));
        enabled.set(false);
        assertNull(support.resolveUserId(token));
    }

    @Test public void disablingDuringAnAcceptedAskCannotDiscardItsOriginalRefundRecovery() {
        var enabled=new AtomicBoolean(true);
        when(config.snapshotValues("chatbot")).thenReturn(Map.of("provider","deepseek","apiKey","fixture","costPerAsk","7"));
        when(tokenSupport.resolveUserId("original-token")).thenAnswer(call->enabled.get()?"original-user":null);
        ReflectionTestUtils.setField(chatbot,"durableBillingEnabled",true);
        when(remote.validateBaseUrl(anyString())).thenAnswer(call->call.getArgument(0));
        when(invocations.createOrFind(any())).thenAnswer(call->{
            ChatInvocation value=call.getArgument(0); value.setState(ChatInvocation.CREATED); return value;
        });
        when(invocations.transition(any(),anyString(),anyString())).thenReturn(true);
        when(credit.fetchCreditBalance("original-token")).thenReturn(new BigDecimal("100"));
        when(credit.deductCredit("original-token",7,"original-request")).thenAnswer(call->{
            enabled.set(false); return new BigDecimal("93");
        });
        when(remote.generate(any(AiProviderAdapter.Request.class)))
                .thenThrow(new IllegalStateException("provider unavailable"));
        doThrow(new AppException("0009","session disabled")).when(credit).refundCredit("original-token","original-request");
        doThrow(new AppException("0009","session disabled")).when(credit).markRefundPending("original-token","original-request");
        assertThrows(AppException.class,()->chatbot.ask(request(),"original-token"));
        verify(sessions).markRefundPending("original-user","original-request");
        assertEquals("0009",assertThrows(AppException.class,()->chatbot.ask(request(),"original-token")).getCode());
        verify(credit,times(1)).deductCredit("original-token",7,"original-request");
        verify(credit,times(1)).refundCredit("original-token","original-request");
    }

    private static ChatbotAskRequestDTO request() {
        var request=new ChatbotAskRequestDTO(); request.setMessage("hello"); request.setRequestId("original-request"); return request;
    }
}
