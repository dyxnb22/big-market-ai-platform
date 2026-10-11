package com.dyx.market.message.job.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class TaskProgressDlqTest {
    @Test public void stableDlqIdentityIncludesTheUserAndFactInsteadOfTheRepairEnvelopeId() {
        String one="{\"id\":\"11111111111\",\"data\":{\"eventId\":\"11111111111\",\"eventType\":\"RAFFLE_DRAW_COMPLETED\",\"userId\":\"user1\",\"orderId\":\"000000000001\"}}";
        String key=RabbitMQDlqConfig.resolveBusinessMessageId("task_progress",one);
        assertEquals(key,RabbitMQDlqConfig.resolveBusinessMessageId("task_progress",one.replace("11111111111","22222222222")));
        assertNotEquals(key,RabbitMQDlqConfig.resolveBusinessMessageId("task_progress",one.replace("user1","user2")));
        assertNotEquals(key,RabbitMQDlqConfig.resolveBusinessMessageId("task_progress",one.replace("000000000001","000000000002")));
        assertTrue(key.length()+":dlq:".length()+20<=128);
        assertEquals("user1",RabbitMQDlqConfig.resolveUserId(one));
    }
    @Test public void progressDeadLettersHaveTheirOwnDurableQueueAndBinding() {
        var config=new RabbitMQDlqConfig();
        assertTrue(config.taskProgressDlq().isDurable());
        assertEquals("task_progress.dlq",config.taskProgressDlqBinding().getDestination());
        assertEquals("task_progress",config.taskProgressDlqBinding().getRoutingKey());
        assertEquals("dlx",config.taskProgressDlqBinding().getExchange());
    }
}
