package com.dyx.market.chatbot.support;

import com.dyx.market.domain.auth.service.IAuthService;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import jakarta.annotation.Resource;

/**
 * 从 Authorization 头解析 userId（openId），用于 chat 会话持久化。
 */
@Component
public class ChatTokenUserSupport {

    @Resource
    private IAuthService authService;

    public String resolveUserId(String authorizationHeader) {
        if (StringUtils.isBlank(authorizationHeader)) {
            return null;
        }
        try {
            var session = authService.authenticatedSession(authorizationHeader);
            return session == null ? null : session.userId();
        } catch (Exception e) {
            return null;
        }
    }
}
