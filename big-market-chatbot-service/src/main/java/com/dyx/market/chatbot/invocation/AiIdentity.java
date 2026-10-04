package com.dyx.market.chatbot.invocation;

import com.dyx.market.domain.auth.service.IAuthService;
import com.dyx.market.domain.auth.util.JwtTokenUtils;
import com.dyx.market.trigger.api.dto.ApiKeyPolicyDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import java.time.Duration;
import java.util.Map;

@Component
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
public class AiIdentity {
    public record Principal(String userId,ApiKeyPolicyDTO key) { }
    private final IAuthService auth;private final WebClient client;private final String url,token;
    public AiIdentity(IAuthService auth,@Qualifier("aiProviderWebClient") WebClient client,
            @Value("${app.auth.service-url:http://127.0.0.1:8081}") String url,
            @Value("${app.auth.internal-service-token:big-market-internal-dev}") String token,
            @Value("${app.config.api-version:v1}") String version) {
        this.auth=auth;this.client=client;this.url=url+"/api/"+version+"/auth/internal/key";this.token=token;
    }
    public Principal authenticate(String authorization,String permission,String model,boolean keyOnly) {
        String value=JwtTokenUtils.extractToken(authorization);
        if(value!=null && value.startsWith("bmk_")) {
            try {
                var body=new java.util.LinkedHashMap<String,Object>();body.put("plaintext",value);body.put("permission",permission);body.put("model",model);
                Response<ApiKeyPolicyDTO> result=client.post().uri(url).header("X-Auth-Internal-Token",token).bodyValue(body)
                    .retrieve().bodyToMono(new ParameterizedTypeReference<Response<ApiKeyPolicyDTO>>(){}).block(Duration.ofSeconds(5));
                if(result==null || !"0000".equals(result.getCode()) || result.getData()==null)throw denied();
                return new Principal(result.getData().getUserId(),result.getData());
            }catch(Exception e){throw denied();}
        }
        if(keyOnly)throw denied();
        var current=auth.authenticatedSession(authorization);
        if(current==null || !current.active() || !current.hasRole("USER"))throw denied();
        return new Principal(current.userId(),null);
    }
    public String operations(String authorization) {
        var current=auth.authenticatedSession(authorization);
        if(current==null || !current.active() || !(current.hasRole("ADMIN")||current.hasRole("OPERATOR")))throw denied();
        return current.userId();
    }
    private static AppException denied(){return new AppException(ResponseCode.Login.TOKEN_ERROR.getCode(),"当前身份或 API Key 不允许此操作");}
}
