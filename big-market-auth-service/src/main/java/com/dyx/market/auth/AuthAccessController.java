package com.dyx.market.auth;

import com.dyx.market.auth.login.LoginApplicationService;
import com.dyx.market.domain.auth.service.IAuthService;
import com.dyx.market.domain.auth.service.ITokenRevocationService;
import com.dyx.market.trigger.api.dto.LoginRequestDTO;
import com.dyx.market.trigger.api.dto.LoginResponseDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import java.util.Optional;

/**
 * 认证 HTTP 接口：登录、Token 校验、登出（吊销）。
 * <p>
 * 路径前缀 {@code /api/{api-version}/auth/}。
 */
@Slf4j
@RestController
@CrossOrigin("${app.config.cross-origin}")
@RequestMapping("/api/${app.config.api-version}/auth/")
public class AuthAccessController {

    private static final long TOKEN_TTL_SECONDS = 24 * 60 * 60L;
    private static final long TOKEN_TTL_MS = TOKEN_TTL_SECONDS * 1_000L;

    @Resource
    private IAuthService authService;

    /** 由共享 {@link com.dyx.market.domain.auth.config.TokenRevocationConfig} 注入。 */
    @Resource
    private ITokenRevocationService tokenRevocationService;

    @Resource
    private LoginApplicationService loginApplicationService;

    @PostMapping("login")
    public Response<LoginResponseDTO> login(@RequestBody LoginRequestDTO request) {
        if (null == request || StringUtils.isBlank(request.getUserId()) || StringUtils.isBlank(request.getPassword())) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), ResponseCode.ILLEGAL_PARAMETER.getInfo());
        }
        String userId = request.getUserId().trim();
        Optional<String> token = loginApplicationService.login(userId, request.getPassword());
        if (token.isEmpty()) {
            log.warn("[AuthAccessController] login denied — invalid credentials userId:{}", userId);
            return Response.<LoginResponseDTO>builder()
                    .code(ResponseCode.Login.TOKEN_ERROR.getCode())
                    .info("账号或密码错误")
                    .build();
        }
        String jwt = token.get();
        String authenticatedUserId = authService.openid(jwt);
        String jti = authService.extractJti(jwt);
        log.info("[AuthAccessController] login success userId:{} jti:{}", authenticatedUserId, jti);
        return Response.<LoginResponseDTO>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(LoginResponseDTO.builder()
                        .userId(authenticatedUserId)
                        .token(jwt)
                        .expiresIn(TOKEN_TTL_SECONDS)
                        .build())
                .build();
    }

    @GetMapping("verify")
    public Response<String> verify(@RequestHeader(value="Authorization",required=false) String token) {
        if (!authService.checkToken(token)) {
            log.warn("[AuthAccessController] verify failed — token rejected");
            return Response.<String>builder()
                    .code(ResponseCode.Login.TOKEN_ERROR.getCode())
                    .info(ResponseCode.Login.TOKEN_ERROR.getInfo())
                    .build();
        }
        String openid = authService.openid(token);
        log.debug("[AuthAccessController] verify success openid:{}", openid);
        return Response.<String>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(openid)
                .build();
    }

    /**
     * 登出 / 吊销：将 Token 的 jti 加入黑名单，后续 verify() 将拒绝该 Token。
     * <p>
     * 幂等——重复吊销已吊销的 Token 仍返回 SUCCESS。
     */
    @PostMapping("logout")
    public Response<String> logout(@RequestHeader("Authorization") String token) {
        String jti = authService.extractJti(token);
        if (jti == null) {
            return Response.<String>builder()
                    .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                    .info("Unable to extract token identifier — token may be malformed")
                    .build();
        }
        long expiresAt = authService.extractExpiration(token);
        if (expiresAt > 0) {
            tokenRevocationService.revoke(jti, expiresAt);
        } else {
            tokenRevocationService.revoke(jti, System.currentTimeMillis() + TOKEN_TTL_MS);
        }
        log.info("[AuthAccessController] token revoked jti:{}", jti);
        return Response.<String>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info("Token revoked successfully")
                .build();
    }

}
