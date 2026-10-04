package com.dyx.market.chatbot.provider;

import java.util.List;

/** HTTP/protocol seam. Implementations never debit assets or retry an uncertain attempt. */
public interface AiProviderAdapter {
    int MAXIMUM_ANSWER_BYTES = 262144;
    record Message(String role, String content) { }
    record Request(String baseUrl, String apiKey, String model, List<Message> messages, int maximumOutputTokens) { }
    record Usage(Long inputTokens, Long outputTokens, Long cacheReadTokens, Long cacheWriteTokens, String version) { }
    record Result(String providerRequestId, String answer, Usage usage) { }

    String validateBaseUrl(String baseUrl);
    Result generate(Request request);
    Result stream(Request request,java.util.function.Consumer<String> chunks);
}
