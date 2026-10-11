package com.dyx.market.market;

import com.dyx.market.domain.chat.adapter.repository.IChatCreditSessionRepository;
import com.dyx.market.trigger.application.ChatCreditApplicationService;
import com.dyx.market.trigger.application.RaffleActivityFacade;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * BM-001：market-service 完整 Spring 上下文必须加载 trigger.application Bean。
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = MarketServiceApplication.class, properties = {
        "spring.cloud.client.hostname=localhost",
        "spring.cloud.client.ip-address=127.0.0.1",
        "spring.main.cloud-platform=none"
})
@ActiveProfiles("test")
public class MarketServiceSpringBootContextTest extends MarketContainerizedContextTestSupport {

    static {
        // New remote references use inert direct URLs in this offline bean-wiring test.
        // Never subscribe to the developer's running Nacos or invoke these RPCs here.
        for (String type : java.util.List.of("IAccountCreditService", "IAccountRewardGrantService",
                "IMarketActivityPoolService", "IMarketRewardFulfillmentService"))
            System.setProperty("com.dyx.market.trigger.api." + type, "dubbo://127.0.0.1:1?lazy=true");
        // 避免 HostInfoEnvironmentPostProcessor 在受限 CI 沙箱中调用 InetAddress.getLocalHost()。
        System.setProperty("spring.cloud.inetutils.preferred-networks", "127.0.0.1");
        System.setProperty("spring.cloud.client.hostname", "localhost");
        System.setProperty("spring.cloud.client.ip-address", "127.0.0.1");
        // 将 Dubbo 本地文件缓存重定向到 ~/.dubbo 之外，不全局修改 user.home
        //（部分环境中修改 user.home 会破坏 Dubbo ApplicationConfig 实例化）。
        java.io.File dubboCache = new java.io.File("target/dubbo-cache");
        dubboCache.mkdirs();
        System.setProperty("dubbo.registry.file", new java.io.File(dubboCache, "registry.properties").getAbsolutePath());
        System.setProperty("dubbo.meta.cache.filePath", new java.io.File(dubboCache, "meta").getAbsolutePath());
        System.setProperty("dubbo.mapping.cache.filePath", new java.io.File(dubboCache, "mapping").getAbsolutePath());
    }

    @MockitoBean
    private RedissonClient redissonClient;

    @Autowired
    private RaffleActivityFacade raffleActivityFacade;

    @Autowired
    private ChatCreditApplicationService chatCreditApplicationService;

    @Autowired
    private IChatCreditSessionRepository chatCreditSessionRepository;

    @Autowired private com.dyx.market.market.pool.ActivityPoolApplicationService activityPools;
    @Autowired private com.dyx.market.domain.activity.adapter.port.IActivityPrizePoolPort poolDraws;
    @Autowired private com.dyx.market.market.reward.TaskProgressApplicationService taskProgress;
    @Autowired private com.dyx.market.domain.reward.port.ITaskProgressOutboxPort taskProgressOutbox;

    @Test
    public void contextLoads_requiredApplicationBeansPresent() {
        assertNotNull(activityPools);
        assertNotNull(poolDraws);
        assertNotNull(taskProgress);
        assertNotNull(taskProgressOutbox);
        assertNotNull(raffleActivityFacade);
        assertNotNull(chatCreditApplicationService);
        assertNotNull(chatCreditSessionRepository);
    }
}
