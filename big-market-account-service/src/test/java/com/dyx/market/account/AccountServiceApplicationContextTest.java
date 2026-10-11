package com.dyx.market.account;

import com.dyx.market.account.application.AccountCreditApplicationService;
import com.dyx.market.account.provider.AccountCreditServiceRPC;
import com.dyx.market.account.provider.AccountQuotaServiceRPC;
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
 * account-service 完整 Spring ApplicationContext 加载测试（Boot 3 升级门禁）。
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = AccountServiceApplication.class, properties = {
        "spring.main.lazy-initialization=false",
        "spring.cloud.client.hostname=localhost",
        "spring.cloud.client.ip-address=127.0.0.1",
        "default-credential-guard.enabled=false"
})
@ActiveProfiles("test")
public class AccountServiceApplicationContextTest extends AccountContainerizedContextTestSupport {

    static {
        System.setProperty("spring.cloud.inetutils.preferred-networks", "127.0.0.1");
        System.setProperty("spring.cloud.client.hostname", "localhost");
        System.setProperty("spring.cloud.client.ip-address", "127.0.0.1");
        java.io.File dubboCache = new java.io.File("target/dubbo-cache");
        dubboCache.mkdirs();
        System.setProperty("dubbo.registry.file", new java.io.File(dubboCache, "registry.properties").getAbsolutePath());
        System.setProperty("dubbo.meta.cache.filePath", new java.io.File(dubboCache, "meta").getAbsolutePath());
        System.setProperty("dubbo.mapping.cache.filePath", new java.io.File(dubboCache, "mapping").getAbsolutePath());
    }

    @MockitoBean
    private RedissonClient redissonClient;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private AccountCreditApplicationService accountCreditApplicationService;

    @Autowired
    private AccountCreditServiceRPC accountCreditServiceRPC;

    @Autowired
    private AccountQuotaServiceRPC accountQuotaServiceRPC;

    @Test
    public void contextLoads_requiredBeansPresent() {
        assertNotNull(applicationContext);
        assertNotNull(accountCreditApplicationService);
        assertNotNull(accountCreditServiceRPC);
        assertNotNull(accountQuotaServiceRPC);
    }
}
