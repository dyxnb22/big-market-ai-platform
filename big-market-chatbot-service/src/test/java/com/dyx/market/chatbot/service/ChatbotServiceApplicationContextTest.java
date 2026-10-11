package com.dyx.market.chatbot.service;

import com.dyx.market.chatbot.application.ChatbotApplicationService;
import com.dyx.market.infrastructure.adapter.repository.ChatRequestIdempotencySupport;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import static org.junit.jupiter.api.Assertions.assertNotNull;

@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = ChatbotServiceApplication.class)
@ActiveProfiles("test")
public class ChatbotServiceApplicationContextTest extends ChatbotContainerizedContextTestSupport {

    static {
        java.io.File dubboCache = new java.io.File("target/dubbo-cache");
        dubboCache.mkdirs();
        System.setProperty("dubbo.registry.file", new java.io.File(dubboCache, "registry.properties").getAbsolutePath());
        System.setProperty("dubbo.meta.cache.filePath", new java.io.File(dubboCache, "meta").getAbsolutePath());
        System.setProperty("dubbo.mapping.cache.filePath", new java.io.File(dubboCache, "mapping").getAbsolutePath());
    }

    @MockitoBean
    private RedissonClient redissonClient;

    @Autowired
    private ChatbotApplicationService chatbotApplicationService;

    @Autowired
    private ChatRequestIdempotencySupport chatRequestIdempotencySupport;

    @Test
    public void contextLoads_redisBackedIdempotencyBeansPresent() {
        assertNotNull(chatbotApplicationService);
        assertNotNull(chatRequestIdempotencySupport);
    }
}
