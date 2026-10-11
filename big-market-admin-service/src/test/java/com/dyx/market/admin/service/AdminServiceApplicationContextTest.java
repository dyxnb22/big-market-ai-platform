package com.dyx.market.admin.service;

import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * GOV-B09：admin-service 最小 Spring 上下文加载测试。
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = AdminServiceApplication.class, properties = {
        "spring.main.lazy-initialization=false",
        "spring.cloud.client.hostname=localhost",
        "nacos.config.sync.enabled=false",
        "default-credential-guard.enabled=false"
})
@ActiveProfiles("test")
public class AdminServiceApplicationContextTest {

    @MockitoBean
    private RedissonClient redissonClient;

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    public void contextLoads() {
        assertNotNull(applicationContext);
    }
}
