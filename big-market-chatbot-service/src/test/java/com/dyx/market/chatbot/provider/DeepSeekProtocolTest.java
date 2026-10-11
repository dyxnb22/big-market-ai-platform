package com.dyx.market.chatbot.provider;

import com.dyx.market.types.exception.AppException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Real WebClient codecs with a controlled transport; no external paid supplier credentials. */
public class DeepSeekProtocolTest {
    private final AtomicInteger sends=new AtomicInteger();
    private DeepSeekProviderAdapter adapter(int status,String body,MediaType type) {
        var client=WebClient.builder().exchangeFunction(request->{
            sends.incrementAndGet();assertEquals("https://api.deepseek.com/v1/chat/completions",request.url().toString());
            assertEquals("Bearer test-only-secret",request.headers().getFirst("Authorization"));
            return Mono.just(ClientResponse.create(HttpStatus.valueOf(status)).header("Content-Type",type.toString()).body(body).build());
        }).build();
        return new DeepSeekProviderAdapter(client,"api.deepseek.com",1);
    }
    private static AiProviderAdapter.Request request() {
        return new AiProviderAdapter.Request("https://api.deepseek.com","test-only-secret","deepseek-chat",
                List.of(new AiProviderAdapter.Message("user","test")),100);
    }
    @Test public void normalizedCacheUsageMatchesPromptWithoutDuplicateWriteCategory() {
        var result=adapter(200,"""
            {"id":"provider-1","choices":[{"message":{"role":"assistant","content":"answer"}}],
             "usage":{"prompt_tokens":10,"completion_tokens":2,"prompt_cache_hit_tokens":4,"prompt_cache_miss_tokens":6}}
            """,MediaType.APPLICATION_JSON).generate(request());
        assertEquals("answer",result.answer());assertEquals(Long.valueOf(10),result.usage().inputTokens());
        assertEquals(Long.valueOf(4),result.usage().cacheReadTokens());assertEquals(Long.valueOf(0),result.usage().cacheWriteTokens());
        assertEquals(1,sends.get());
    }
    @Test public void missingOrContradictoryUsageRemainsUnconfirmed() {
        var result=adapter(200,"""
            {"choices":[{"message":{"role":"assistant","content":"answer"}}],
             "usage":{"prompt_tokens":10,"completion_tokens":2,"prompt_cache_hit_tokens":4,"prompt_cache_miss_tokens":7}}
            """,MediaType.APPLICATION_JSON).generate(request());
        assertNull(result.usage());assertEquals(1,sends.get());
    }
    @Test public void optionalResponseFieldsDoNotDiscardAConfirmedAnswer() {
        var result=adapter(200,"""
            {"id":"optional","choices":[{"message":{"role":"assistant","content":"原回答","reasoning_content":null,"tool_calls":[]}}],
             "usage":{"prompt_tokens":10,"completion_tokens":2,"prompt_cache_hit_tokens":0,"prompt_cache_miss_tokens":10}}
            """,MediaType.APPLICATION_JSON).generate(request());
        assertEquals("原回答",result.answer());assertNotNull(result.usage());assertEquals(1,sends.get());
    }
    @Test public void streamIgnoresOptionalFieldsAndAcceptsUsageOnlyTerminalChunk() {
        var chunks=new ArrayList<String>();
        var result=adapter(200,"""
            data: {"id":"optional-stream","choices":[{"delta":{"role":"assistant","content":"结果😀","reasoning_content":null,"tool_calls":[]}}]}

            data: {"id":"optional-stream","choices":[],"usage":{"prompt_tokens":10,"completion_tokens":2,"prompt_cache_hit_tokens":4,"prompt_cache_miss_tokens":6}}

            data: [DONE]

            """,MediaType.TEXT_EVENT_STREAM).stream(request(),chunks::add);
        assertEquals(List.of("结果😀"),chunks);assertEquals("结果😀",result.answer());
        assertEquals(Long.valueOf(4),result.usage().cacheReadTokens());assertEquals(1,sends.get());
    }
    @Test public void explicitRejectionHasNoTransportRetry() {
        var error=assertThrows(ProviderCallException.class,()->adapter(401,"{}",MediaType.APPLICATION_JSON).generate(request()));
        assertEquals(ProviderCallException.Outcome.REJECTED,error.outcome());assertEquals(1,sends.get());
    }
    @Test public void insufficientProviderBalanceIsConfirmedRejectionForBothTransports() {
        var adapter=adapter(402,"{}",MediaType.APPLICATION_JSON);
        assertEquals(ProviderCallException.Outcome.REJECTED,assertThrows(ProviderCallException.class,()->adapter.generate(request())).outcome());
        assertEquals(ProviderCallException.Outcome.REJECTED,assertThrows(ProviderCallException.class,()->adapter.stream(request(),part->fail("Rejected request must not emit content"))).outcome());
    }
    @Test public void serverErrorAndBrokenResponseAreUnknownRatherThanProofOfNoExecution() {
        var error=assertThrows(ProviderCallException.class,()->adapter(500,"{}",MediaType.APPLICATION_JSON).generate(request()));
        assertEquals(ProviderCallException.Outcome.UNKNOWN,error.outcome());assertEquals(1,sends.get());
        assertEquals(ProviderCallException.Outcome.UNKNOWN,assertThrows(ProviderCallException.class,
                ()->adapter(200,"{broken",MediaType.APPLICATION_JSON).generate(request())).outcome());
        assertEquals(2,sends.get());
    }
    @Test public void streamRequiresTerminalMarkerAndPersistsExactDeltaOrder() {
        var chunks=new ArrayList<String>();
        var result=adapter(200,"""
            data: {"id":"s1","choices":[{"delta":{"content":"one"}}]}

            data: {"id":"s1","choices":[{"delta":{"content":"two"}}],"usage":{"prompt_tokens":10,"completion_tokens":2,"prompt_cache_hit_tokens":0,"prompt_cache_miss_tokens":10}}

            data: [DONE]

            """,MediaType.TEXT_EVENT_STREAM).stream(request(),chunks::add);
        assertEquals(List.of("one","two"),chunks);assertEquals("onetwo",result.answer());assertNotNull(result.usage());assertEquals(1,sends.get());
    }
    @Test public void truncatedStreamCannotBeRepeatedToInventAnotherAnswer() {
        var error=assertThrows(ProviderCallException.class,()->adapter(200,"data: {\"id\":\"s1\",\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n",MediaType.TEXT_EVENT_STREAM)
                .stream(request(),part->{}));
        assertEquals(ProviderCallException.Outcome.UNKNOWN,error.outcome());assertEquals(1,sends.get());
    }
    @Test public void credentialedPathsAndUnlistedHostsAreRejectedBeforeTransport() {
        var adapter=adapter(200,"{}",MediaType.APPLICATION_JSON);
        for(String url:List.of("http://api.deepseek.com","https://api.deepseek.com/v1","https://secret@api.deepseek.com","https://api.deepseek.com?key=x","https://127.0.0.1"))
            assertThrows(AppException.class,()->adapter.validateBaseUrl(url));
        assertEquals(0,sends.get());
    }
    @Test public void finiteTextContractDisablesDefaultThinkingForBothTransports() throws Exception {
        var captured=new ArrayList<String>();
        var client=WebClient.builder().exchangeFunction(request->{
            var output=new org.springframework.mock.http.client.reactive.MockClientHttpRequest(request.method(),request.url());
            request.body().insert(output,new org.springframework.web.reactive.function.BodyInserter.Context(){
                public List<org.springframework.http.codec.HttpMessageWriter<?>> messageWriters(){return org.springframework.web.reactive.function.client.ExchangeStrategies.withDefaults().messageWriters();}
                public java.util.Optional<org.springframework.http.server.reactive.ServerHttpRequest> serverRequest(){return java.util.Optional.empty();}
                public java.util.Map<String,Object> hints(){return java.util.Map.of();}
            }).block();
            captured.add(output.getBodyAsString().block());
            return Mono.just(ClientResponse.create(HttpStatus.UNAUTHORIZED).build());
        }).build();
        var adapter=new DeepSeekProviderAdapter(client,"api.deepseek.com",1);
        assertThrows(ProviderCallException.class,()->adapter.generate(request()));
        assertThrows(ProviderCallException.class,()->adapter.stream(request(),part->{}));
        assertEquals(2,captured.size());var json=new com.fasterxml.jackson.databind.ObjectMapper();
        for(String value:captured){var payload=json.readTree(value);assertEquals("disabled",payload.path("thinking").path("type").asText());assertEquals(100,payload.path("max_tokens").asInt());}
    }
}
