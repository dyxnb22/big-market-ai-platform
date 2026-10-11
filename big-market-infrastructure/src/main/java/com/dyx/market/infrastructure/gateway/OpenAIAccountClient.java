package com.dyx.market.infrastructure.gateway;

import com.dyx.market.infrastructure.gateway.dto.AdjustQuotaRequestDTO;
import com.dyx.market.infrastructure.gateway.dto.AdjustQuotaResponseDTO;
import com.dyx.market.types.common.Response;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;

/**
 * OpenAI 应用项目账户服务网关客户端（替代原 Retrofit 实现）。
 * <p>
 * 使用 Spring Boot 4 原生 {@link RestClient}，随 Boot 内置 Jackson 3 序列化，
 * 不再绑定 converter-jackson（Jackson 2）。非 2xx 不抛错，交由调用方按
 * 响应体业务码判定——与原 Retrofit {@code Response} 包装语义一致。
 */
@Service
public class OpenAIAccountClient {

    private static final String ADJUST_QUOTA_PATH = "/api/v1/account/adjust_quota";

    private final RestClient restClient;

    public OpenAIAccountClient(RestClient.Builder builder,
                               @Value("${gateway.config.apiHost}") String apiHost) {
        this.restClient = builder.baseUrl(apiHost).build();
    }

    public Response<AdjustQuotaResponseDTO> adjustQuota(AdjustQuotaRequestDTO requestDTO) {
        return restClient.post()
                .uri(ADJUST_QUOTA_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(requestDTO)
                .retrieve()
                .onStatus(status -> true, (request, response) -> {
                    // 非 2xx 交由调用方按响应体业务码判定（原 Retrofit 语义）。
                })
                .body(new ParameterizedTypeReference<Response<AdjustQuotaResponseDTO>>() { });
    }
}
