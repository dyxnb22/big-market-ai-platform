package com.dyx.market.chatbot.provider;

import io.netty.channel.ChannelOption;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

import java.time.Duration;

@Configuration
public class ProviderClientConfiguration {
    @Bean(destroyMethod = "dispose")
    public ConnectionProvider aiProviderConnections(
            @Value("${chatbot.remote.max-connections:32}") int connections) {
        if (connections < 1 || connections > 256) throw new IllegalArgumentException("Invalid provider connection limit");
        return ConnectionProvider.builder("ai-provider").maxConnections(connections)
                .pendingAcquireMaxCount(connections).pendingAcquireTimeout(Duration.ofSeconds(3))
                .maxIdleTime(Duration.ofSeconds(30)).maxLifeTime(Duration.ofMinutes(5)).build();
    }

    @Bean
    public WebClient aiProviderWebClient(ConnectionProvider aiProviderConnections,
            @Value("${chatbot.remote.response-timeout-seconds:30}") int timeout) {
        if (timeout < 1 || timeout > 120) throw new IllegalArgumentException("Invalid provider response timeout");
        HttpClient http = HttpClient.create(aiProviderConnections)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 5000)
                .responseTimeout(Duration.ofSeconds(timeout)).followRedirect(false).disableRetry(true);
        return WebClient.builder().clientConnector(new ReactorClientHttpConnector(http))
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(1024 * 1024)).build();
    }
}
