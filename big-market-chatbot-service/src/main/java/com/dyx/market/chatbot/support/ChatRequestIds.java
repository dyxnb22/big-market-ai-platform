package com.dyx.market.chatbot.support;

import java.security.SecureRandom;
import java.util.Base64;

/** 112 位随机请求号，19 字符，适配 32 字符用户的旧退款业务号 VARCHAR(64)。 */
public final class ChatRequestIds {
    private static final SecureRandom RANDOM = new SecureRandom();
    private ChatRequestIds() {}
    public static String generate() {
        byte[] bytes = new byte[14];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
