package com.dyx.market.auth.service;

import com.dyx.market.auth.AuthAccessController;
import com.dyx.market.domain.auth.service.IAuthService;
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
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * GOV-B09：auth-service 不启用懒加载的上下文测试，用于校验 Bean 提前装配。
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = AuthServiceApplication.class, properties = {
        "spring.main.lazy-initialization=false",
        "spring.cloud.client.hostname=localhost",
        "spring.cloud.client.ip-address=127.0.0.1",
        "default-credential-guard.enabled=false",
        "app.auth.session-check-enabled=true"
})
@ActiveProfiles("test")
public class AuthServiceApplicationContextTest {

    @MockitoBean
    private RedissonClient redissonClient;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private IAuthService authService;

    @Autowired
    private AuthAccessController authAccessController;

    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired private com.dyx.market.auth.user.AuthUserRepository users;

    @Test
    public void persistentSeedDoesNotReplaceRotatedPasswordOrDisabledStatus() {
        users.ensureSeed("disabled-fixture", "rotated-hash");
        jdbc.update("UPDATE auth_user SET status='disabled' WHERE user_id='disabled-fixture'");
        users.ensureSeed("disabled-fixture", "bootstrap-hash");
        var user = users.findByUserId("disabled-fixture").orElseThrow();
        assertEquals("rotated-hash", user.passwordHash()); assertEquals("disabled", user.status());
    }

    @Test
    public void contextLoads_requiredBeansPresent() {
        assertNotNull(applicationContext);
        assertNotNull(authService);
        assertNotNull(authAccessController);
    }
}
