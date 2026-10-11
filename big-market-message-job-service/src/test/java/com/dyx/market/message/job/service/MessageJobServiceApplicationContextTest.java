package com.dyx.market.message.job.service;

import com.dyx.market.domain.chat.adapter.repository.IChatCreditSessionRepository;
import com.dyx.market.message.job.config.ChatRefundReconcileJob;
import com.dyx.market.message.job.config.MessageJobLocalAccountReadAdapter;
import com.dyx.market.message.job.config.OutboxSchemaValidator;
import com.dyx.market.trigger.adapter.IAccountReadAdapter;
import com.dyx.market.trigger.application.ChatCreditApplicationService;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * BM-002：message-job-service 完整 Spring 上下文必须加载 ChatCredit 对账 Bean。
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes = MessageJobServiceApplication.class)
@ActiveProfiles("test")
public class MessageJobServiceApplicationContextTest extends MessageJobContainerizedContextTestSupport {

    static {
        // New remote references use inert direct URLs in this offline bean-wiring test.
        // Never subscribe to the developer's running Nacos or invoke these RPCs here.
        for (String type : java.util.List.of("IAccountCreditService", "IAccountRewardGrantService",
                "IMarketActivityPoolService", "IMarketRewardFulfillmentService", "IMarketTaskProgressService"))
            System.setProperty("com.dyx.market.trigger.api." + type, "dubbo://127.0.0.1:1?lazy=true");
        java.io.File dubboCache = new java.io.File("target/dubbo-cache");
        dubboCache.mkdirs();
        System.setProperty("dubbo.registry.file", new java.io.File(dubboCache, "registry.properties").getAbsolutePath());
        System.setProperty("dubbo.meta.cache.filePath", new java.io.File(dubboCache, "meta").getAbsolutePath());
        System.setProperty("dubbo.mapping.cache.filePath", new java.io.File(dubboCache, "mapping").getAbsolutePath());
    }

    @MockitoBean
    private RedissonClient redissonClient;

    @MockitoBean
    private OutboxSchemaValidator outboxSchemaValidator;

    @Autowired
    private ChatCreditApplicationService chatCreditApplicationService;

    @Autowired
    private IAccountReadAdapter accountReadAdapter;

    @Autowired
    private MessageJobLocalAccountReadAdapter messageJobLocalAccountReadAdapter;

    @Autowired
    private ChatRefundReconcileJob chatRefundReconcileJob;

    @Autowired
    private IChatCreditSessionRepository chatCreditSessionRepository;

    @Autowired private com.dyx.market.domain.award.adapter.port.IBudgetAwardFulfillmentPort poolAwards;
    @Autowired private com.dyx.market.message.job.reward.ActivityPoolReconcileJob poolRecovery;
    @Autowired private com.dyx.market.message.job.reward.TaskProgressConsumer taskProgressConsumer;
    @Autowired private com.dyx.market.message.job.config.RabbitMQDlqConfig dlqConfig;

    @Test
    public void contextLoads_requiredBeansPresent() {
        assertNotNull(poolAwards);
        assertNotNull(poolRecovery);
        assertNotNull(taskProgressConsumer);
        assertNotNull(dlqConfig.taskProgressDlqBinding());
        assertNotNull(chatCreditApplicationService);
        assertNotNull(accountReadAdapter);
        assertSame(messageJobLocalAccountReadAdapter, accountReadAdapter);
        assertNotNull(chatRefundReconcileJob);
        assertNotNull(chatCreditSessionRepository);
    }
}
