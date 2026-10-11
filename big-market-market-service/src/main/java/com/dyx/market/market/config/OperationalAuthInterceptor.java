package com.dyx.market.market.config;

import com.dyx.market.types.util.JsonUtils;
import com.dyx.market.domain.auth.service.AdminAccessService;
import com.dyx.market.types.common.OperationalAuthConstants;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.types.enums.ResponseCode;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * 运营类接口鉴权：ERP、armory 等路径统一校验管理员身份。
 */
@Component
public class OperationalAuthInterceptor implements HandlerInterceptor {

    private final AdminAccessService adminAccessService;

    public OperationalAuthInterceptor(AdminAccessService adminAccessService) {
        this.adminAccessService = adminAccessService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String operator = adminAccessService.authenticatedOperator(
                request.getHeader("X-Admin-Token"), request.getHeader("Authorization"));
        if (operator == null) {
            writeError(response);
            return false;
        }
        request.setAttribute(OperationalAuthConstants.AUTH_PASSED_ATTR, Boolean.TRUE);
        request.setAttribute(OperationalAuthConstants.OPERATOR_ATTR, operator);
        return true;
    }

    private void writeError(HttpServletResponse response) throws IOException {
        String code = ResponseCode.APP_TOKEN_ERROR.getCode();
        response.setContentType("application/json;charset=UTF-8");
        response.setStatus(com.dyx.market.types.web.ResponseHttpStatusMapper.toStatusCode(code));
        response.getWriter().write(JsonUtils.toJSONString(Response.builder()
                .code(code)
                .info(ResponseCode.APP_TOKEN_ERROR.getInfo())
                .build()));
    }
}
