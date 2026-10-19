package com.dyx.market.infrastructure.gateway;

import com.dyx.market.infrastructure.gateway.dto.AdjustQuotaRequestDTO;
import com.dyx.market.infrastructure.gateway.dto.AdjustQuotaResponseDTO;
import com.dyx.market.types.common.Response;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.http.MediaType;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;

/**
 * OpenAI 应用项目账户服务网关客户端（替代原 Retrofit 实现）。
 * <p>
 * 使用 Spring Boot 4 原生 {@link RestClient}，随 Boot 内置 Jackson 3 序列化，
 * 不再绑定 converter-jackson（Jackson 2）。调额请求没有远端幂等键，禁止自动重试或
 * 重定向；HTTP 状态与响应体业务码都必须成功，才能确认本次调额。
 */
@Service
public class OpenAIAccountClient implements AutoCloseable {

    private static final String ADJUST_QUOTA_PATH = "/api/v1/account/adjust_quota";

    private final RestClient restClient;
    private final HttpComponentsClientHttpRequestFactory requestFactory;

    public OpenAIAccountClient(RestClient.Builder builder,
                               @Value("${gateway.config.apiHost}") String apiHost) {
        this.requestFactory = ClientHttpRequestFactoryBuilder.httpComponents()
                .withHttpClientCustomizer(http -> http.disableAutomaticRetries().disableRedirectHandling())
                .build(HttpClientSettings.defaults().withTimeouts(Duration.ofSeconds(10), Duration.ofSeconds(10)));
        this.restClient = builder.clone().requestFactory(requestFactory).baseUrl(apiHost).build();
    }

    public Response<AdjustQuotaResponseDTO> adjustQuota(AdjustQuotaRequestDTO requestDTO) {
        return restClient.post()
                .uri(ADJUST_QUOTA_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(requestDTO)
                .retrieve()
                .onStatus(status -> !status.is2xxSuccessful(), (request, response) -> {
                    throw new RestClientResponseException("Quota adjustment HTTP request failed",
                            response.getStatusCode().value(), response.getStatusText(), response.getHeaders(),
                            new byte[0], null);
                })
                .body(new ParameterizedTypeReference<Response<AdjustQuotaResponseDTO>>() { });
    }

    @Override
    @PreDestroy
    public void close() throws Exception {
        requestFactory.destroy();
    }
}
