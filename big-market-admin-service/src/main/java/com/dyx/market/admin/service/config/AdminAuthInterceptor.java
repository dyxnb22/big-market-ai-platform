package com.dyx.market.admin.service.config;

import com.dyx.market.types.util.JsonUtils;
import com.dyx.market.domain.auth.service.IAuthService;
import com.dyx.market.domain.auth.service.AuthSession;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.types.enums.ResponseCode;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * 使用一次当前会话查询确认 ADMIN 角色，再保存规范用户 ID。
 */
@Component
public class AdminAuthInterceptor implements HandlerInterceptor {

    private final IAuthService authService;

    public AdminAuthInterceptor(IAuthService authService) {
        this.authService = authService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String authHeader = request.getHeader("Authorization");
        if (StringUtils.isBlank(authHeader)) {
            writeError(response, ResponseCode.Login.TOKEN_ERROR.getCode(), ResponseCode.Login.TOKEN_ERROR.getInfo());
            return false;
        }

        AuthSession session = authService.authenticatedSession(authHeader);
        if (session == null || !session.active()) {
            writeError(response, ResponseCode.Login.TOKEN_ERROR.getCode(), ResponseCode.Login.TOKEN_ERROR.getInfo());
            return false;
        }

        String openid = session.userId();
        if (StringUtils.isBlank(openid)) {
            writeError(response, ResponseCode.Login.TOKEN_ERROR.getCode(), ResponseCode.Login.TOKEN_ERROR.getInfo());
            return false;
        }

        if (!session.hasRole("ADMIN")) {
            writeError(response, ResponseCode.APP_TOKEN_ERROR.getCode(), ResponseCode.APP_TOKEN_ERROR.getInfo());
            return false;
        }

        request.setAttribute("userId", openid);
        return true;
    }

    private void writeError(HttpServletResponse response, String code, String info) throws IOException {
        response.setContentType("application/json;charset=UTF-8");
        response.setStatus(com.dyx.market.types.web.ResponseHttpStatusMapper.toStatusCode(code));
        response.getWriter().write(JsonUtils.toJSONString(Response.builder()
                .code(code)
                .info(info)
                .build()));
    }

}
