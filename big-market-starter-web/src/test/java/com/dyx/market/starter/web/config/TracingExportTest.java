package com.dyx.market.starter.web.config;

import com.dyx.market.starter.web.redis.RedissonClientAutoConfiguration;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class TracingExportTest {

    @Test
    void bootAutoConfigurationCreatesAndExportsSpansToTheConfiguredOtlpEndpoint() throws Exception {
        AtomicReference<byte[]> received = new AtomicReference<>();
        HttpServer collector = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        collector.createContext("/v1/traces", exchange -> {
            received.set(exchange.getRequestBody().readAllBytes());
            exchange.getResponseHeaders().set("Content-Type", "application/x-protobuf");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        collector.start();
        try {
            new ApplicationContextRunner().withUserConfiguration(TracingConfiguration.class)
                    .withPropertyValues("spring.application.name=tracing-regression",
                            "management.tracing.sampling.probability=1.0",
                            "management.opentelemetry.tracing.export.otlp.endpoint=http://127.0.0.1:"
                                    + collector.getAddress().getPort() + "/v1/traces")
                    .run(context -> {
                        assertNull(context.getStartupFailure());
                        assertEquals(1, context.getBeansOfType(Tracer.class).size(), "Boot must configure the tracer");
                        assertFalse(context.getBeansOfType(SpanExporter.class).isEmpty(), "OTLP reporting must be configured");
                        context.getBean(Tracer.class).nextSpan().name("quota-adjustment-regression").start().end();
                        var flush = context.getBean(SdkTracerProvider.class).forceFlush().join(5, TimeUnit.SECONDS);
                        assertTrue(flush.isSuccess());
                        assertNotNull(received.get(), "The configured endpoint must receive an actual span");
                        assertTrue(new String(received.get(), StandardCharsets.ISO_8859_1)
                                .contains("quota-adjustment-regression"));
                    });
        } finally {
            collector.stop(0);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = RedissonClientAutoConfiguration.class)
    static class TracingConfiguration { }
}
