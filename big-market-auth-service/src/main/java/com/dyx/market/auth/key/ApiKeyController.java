package com.dyx.market.auth.key;

import com.dyx.market.domain.auth.service.AuthSession;
import com.dyx.market.domain.auth.service.IAuthService;
import com.dyx.market.trigger.api.dto.ApiKeyPolicyDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

@RestController
@RequestMapping("/api/${app.config.api-version}/auth")
@ConditionalOnProperty(name="app.auth.keys.storage-enabled",havingValue="true")
public class ApiKeyController {
    public record Verification(String plaintext,String permission,String model) { }
    private final ApiKeyApplicationService keys;
    private final IAuthService auth;
    @Value("${app.auth.keys.enabled:false}") private boolean enabled;
    @Value("${app.auth.internal-service-token:${app.internal-rpc.token:}}") private String internalToken;
    public ApiKeyController(ApiKeyApplicationService keys,IAuthService auth) { this.keys=keys; this.auth=auth; }
    @GetMapping("/keys") public Response<List<ApiKeyPolicyDTO>> list(@RequestHeader("Authorization") String token) {
        return ApiResponses.execute(()->keys.list(session(token).userId()));
    }
    @PostMapping("/keys") public Response<ApiKeyApplicationService.Created> create(@RequestHeader("Authorization") String token,
            @RequestBody ApiKeyApplicationService.Create request) {
        return ApiResponses.execute(()->{
            if(!enabled) throw new AppException(ResponseCode.APP_TOKEN_ERROR.getCode(),"暂未开放 API Key 创建");
            return keys.create(session(token),request);
        });
    }
    @DeleteMapping("/keys/{id}") public Response<ApiKeyPolicyDTO> revoke(@RequestHeader("Authorization") String token,@PathVariable String id) {
        return ApiResponses.execute(()->keys.revoke(session(token).userId(),id));
    }
    @PostMapping("/internal/key") public Response<ApiKeyPolicyDTO> authenticate(
            @RequestHeader(value="X-Auth-Internal-Token",required=false) String token,@RequestBody Verification request) {
        return ApiResponses.execute(()->{
            if(internalToken==null || internalToken.isBlank() || token==null || !MessageDigest.isEqual(
                    internalToken.getBytes(StandardCharsets.UTF_8),token.getBytes(StandardCharsets.UTF_8)))
                throw new AppException(ResponseCode.APP_TOKEN_ERROR.getCode(),"内部认证令牌无效");
            if(request==null || !enabled) throw new AppException(ResponseCode.Login.TOKEN_ERROR.getCode(),"API Key 接入暂不可用");
            return keys.authenticate(request.plaintext(),request.permission(),request.model());
        });
    }
    private AuthSession session(String token) {
        AuthSession session=auth.authenticatedSession(token);
        if(session==null || !session.active()) throw new AppException(ResponseCode.Login.TOKEN_ERROR.getCode(),"登录已失效，请重新登录");
        return session;
    }
}
