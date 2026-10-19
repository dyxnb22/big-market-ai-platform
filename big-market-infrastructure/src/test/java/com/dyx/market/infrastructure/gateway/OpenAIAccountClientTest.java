package com.dyx.market.infrastructure.gateway;

import com.dyx.market.infrastructure.gateway.dto.AdjustQuotaRequestDTO;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration;
import org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class OpenAIAccountClientTest {

    private HttpServer upstream;
    private AnnotationConfigApplicationContext context;
    private final AtomicInteger requests = new AtomicInteger();
    private volatile int firstStatus = 200;
    private String requestBody;

    @BeforeEach
    void setUp() throws Exception {
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/api/v1/account/adjust_quota", exchange -> {
            requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            int attempt = requests.incrementAndGet();
            byte[] body = "{\"code\":\"0000\",\"info\":\"accepted\",\"data\":{\"totalQuota\":5,\"surplusQuota\":5}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            if (attempt == 1 && firstStatus == 302) {
                exchange.getResponseHeaders().set("Location", "/quota-redirect-target");
            }
            exchange.sendResponseHeaders(attempt == 1 ? firstStatus : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        upstream.createContext("/quota-redirect-target", exchange -> {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        upstream.start();
        context = new AnnotationConfigApplicationContext();
        context.register(SslAutoConfiguration.class, HttpClientAutoConfiguration.class,
                ImperativeHttpClientAutoConfiguration.class, RestClientAutoConfiguration.class);
        context.refresh();
    }

    @AfterEach
    void tearDown() {
        if (context != null) context.close();
        if (upstream != null) upstream.stop(0);
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 503})
    void anAmbiguousFailureNeverRepeatsTheQuotaAdjustment(int status) throws Exception {
        firstStatus = status;
        try (OpenAIAccountClient client = client()) {
            RestClientResponseException failure = assertThrows(RestClientResponseException.class,
                    () -> client.adjustQuota(request()));
            assertEquals(status, failure.getStatusCode().value());
            assertEquals(1, requests.get(), "A request without a remote idempotency key must not be replayed");
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 400, 500})
    void aSuccessBusinessCodeCannotOverrideAnUnsuccessfulHttpStatus(int status) throws Exception {
        firstStatus = status;
        try (OpenAIAccountClient client = client()) {
            RestClientResponseException failure = assertThrows(RestClientResponseException.class,
                    () -> client.adjustQuota(request()));
            assertEquals(status, failure.getStatusCode().value());
            assertEquals(1, requests.get());
        }
    }

    @Test
    void successfulAdjustmentKeepsTheExistingRequestAndResponseContract() throws Exception {
        try (OpenAIAccountClient client = client()) {
            assertEquals("0000", client.adjustQuota(request()).getCode());
            assertEquals(1, requests.get());
            assertTrue(requestBody.contains("\"openid\":\"audit-user\""));
            assertTrue(requestBody.contains("\"increaseQuota\":5"));
        }
    }

    private OpenAIAccountClient client() {
        return new OpenAIAccountClient(context.getBean(RestClient.Builder.class),
                "http://127.0.0.1:" + upstream.getAddress().getPort());
    }

    private AdjustQuotaRequestDTO request() {
        return AdjustQuotaRequestDTO.builder().appId("audit-app").appToken("audit-fixture")
                .openid("audit-user").increaseQuota(5).build();
    }

}
