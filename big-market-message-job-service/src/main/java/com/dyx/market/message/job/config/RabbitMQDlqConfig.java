package com.dyx.market.message.job.config;

import com.dyx.market.types.util.JsonUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.dyx.market.infrastructure.dao.IMqDeadLetterDao;
import com.dyx.market.infrastructure.dao.po.MqDeadLetter;
import com.dyx.market.domain.reward.model.TaskProgressEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.util.DigestUtils;
import org.apache.commons.lang3.StringUtils;
import com.rabbitmq.client.Channel;

import jakarta.annotation.Resource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * RabbitMQ 死信队列（DLQ）配置：旧四个队列、reward_grant 与 task_progress。
 * <p>
 * 主队列通过 {@code @RabbitListener @Argument} 声明 {@code x-dead-letter-exchange=dlx}；
 * 本类提供 DLX DirectExchange、*.dlq 队列及绑定，将死信路由到对应 DLQ。
 * <p>
 * DLQ 消费者将消息持久化到 {@code mq_dead_letter} 表后 ack；人工复核后由显式启用的 {@link DlqReplayJob} 重放。
 */
@Slf4j
@Configuration
public class RabbitMQDlqConfig {

    static final String DLX = "dlx";

    static final String QUEUE_ACTIVITY_SKU_STOCK_ZERO = "activity_sku_stock_zero";
    static final String QUEUE_CREDIT_ADJUST_SUCCESS = "credit_adjust_success";
    static final String QUEUE_SEND_REBATE = "send_rebate";
    static final String QUEUE_SEND_AWARD = "send_award";
    static final String QUEUE_REWARD_GRANT = "reward_grant";
    static final String QUEUE_TASK_PROGRESS = TaskProgressEvent.TOPIC;

    @Resource
    private IMqDeadLetterDao mqDeadLetterDao;

    @Resource
    private com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy dbRouter;

    @Value("${job.dlq-replay.max-consume-failures:5}")
    private int maxConsumeFailures;

    @Value("${job.dlq-replay.persist-failure-backoff-ms:2000}")
    private long persistFailureBackoffMs;

    @Bean
    public DirectExchange dlxExchange() {
        return new DirectExchange(DLX, true, false);
    }

    @Bean
    public Queue activitySkuStockZeroDlq() {
        return QueueBuilder.durable("activity_sku_stock_zero.dlq").build();
    }

    @Bean
    public Queue creditAdjustSuccessDlq() {
        return QueueBuilder.durable("credit_adjust_success.dlq").build();
    }

    @Bean
    public Queue sendRebateDlq() {
        return QueueBuilder.durable("send_rebate.dlq").build();
    }

    @Bean
    public Queue sendAwardDlq() {
        return QueueBuilder.durable("send_award.dlq").build();
    }

    @Bean
    public Queue rewardGrantDlq() {
        return QueueBuilder.durable("reward_grant.dlq").build();
    }

    @Bean
    public Queue taskProgressDlq() { return QueueBuilder.durable("task_progress.dlq").build(); }

    @Bean
    public Binding taskProgressDlqBinding() {
        return BindingBuilder.bind(taskProgressDlq()).to(dlxExchange()).with(QUEUE_TASK_PROGRESS);
    }

    @Bean
    public Binding rewardGrantDlqBinding() {
        return BindingBuilder.bind(rewardGrantDlq()).to(dlxExchange()).with(QUEUE_REWARD_GRANT);
    }

    @Bean
    public Binding activitySkuStockZeroDlqBinding() {
        return BindingBuilder.bind(activitySkuStockZeroDlq()).to(dlxExchange()).with(QUEUE_ACTIVITY_SKU_STOCK_ZERO);
    }

    @Bean
    public Binding creditAdjustSuccessDlqBinding() {
        return BindingBuilder.bind(creditAdjustSuccessDlq()).to(dlxExchange()).with(QUEUE_CREDIT_ADJUST_SUCCESS);
    }

    @Bean
    public Binding sendRebateDlqBinding() {
        return BindingBuilder.bind(sendRebateDlq()).to(dlxExchange()).with(QUEUE_SEND_REBATE);
    }

    @Bean
    public Binding sendAwardDlqBinding() {
        return BindingBuilder.bind(sendAwardDlq()).to(dlxExchange()).with(QUEUE_SEND_AWARD);
    }

    @RabbitListener(queues = "activity_sku_stock_zero.dlq", ackMode = "MANUAL")
    public void onActivitySkuStockZeroDlq(Message message, Channel channel) {
        persistDeadLetter(QUEUE_ACTIVITY_SKU_STOCK_ZERO, message, channel);
    }

    @RabbitListener(queues = "credit_adjust_success.dlq", ackMode = "MANUAL")
    public void onCreditAdjustSuccessDlq(Message message, Channel channel) {
        persistDeadLetter(QUEUE_CREDIT_ADJUST_SUCCESS, message, channel);
    }

    @RabbitListener(queues = "send_rebate.dlq", ackMode = "MANUAL")
    public void onSendRebateDlq(Message message, Channel channel) {
        persistDeadLetter(QUEUE_SEND_REBATE, message, channel);
    }

    @RabbitListener(queues = "send_award.dlq", ackMode = "MANUAL")
    public void onSendAwardDlq(Message message, Channel channel) {
        persistDeadLetter(QUEUE_SEND_AWARD, message, channel);
    }

    @RabbitListener(queues = "reward_grant.dlq", ackMode = "MANUAL")
    public void onRewardGrantDlq(Message message, Channel channel) {
        persistDeadLetter(QUEUE_REWARD_GRANT, message, channel);
    }

    @RabbitListener(queues = "task_progress.dlq", ackMode = "MANUAL")
    public void onTaskProgressDlq(Message message, Channel channel) {
        persistDeadLetter(QUEUE_TASK_PROGRESS, message, channel);
    }

    private void persistDeadLetter(String originalQueue, Message message, Channel channel) {
        String payload = new String(message.getBody(), StandardCharsets.UTF_8);
        String businessMessageId = resolveBusinessMessageId(originalQueue, payload);
        String userId = resolveUserId(payload);
        try {
            if (StringUtils.isNotBlank(userId)) {
                dbRouter.doRouter(userId);
            } else {
                dbRouter.setDBKey(1);
            }
            persistDeadLetterOnCurrentShard(originalQueue, payload, businessMessageId);
            channel.basicAck(message.getMessageProperties().getDeliveryTag(), false);
        } catch (Exception e) {
            // 数据库是审计与重放的交接点；在数据库接受记录前，RabbitMQ 中仍是唯一持久副本，
            // 因此应重新入队，而不是拒绝并丢弃消息。
            sleepBeforeRequeue();
            try {
                channel.basicNack(message.getMessageProperties().getDeliveryTag(), false, true);
            } catch (Exception nackEx) {
                log.error("[DLQ] failed to requeue message queue:{}", originalQueue, nackEx);
            }
            log.error("[DLQ] persistence failed; message requeued queue:{} businessMessageId:{} payloadLength:{}",
                    originalQueue, businessMessageId, message.getBody().length, e);
        } finally {
            dbRouter.clear();
        }
    }

    private void persistDeadLetterOnCurrentShard(String originalQueue, String payload, String businessMessageId) {
        int reactivated = mqDeadLetterDao.reactivateReplayed(businessMessageId, maxConsumeFailures);
        if (reactivated > 0) {
            MqDeadLetter latest = mqDeadLetterDao.queryLatestByBusinessMessageId(businessMessageId);
            if (latest != null && "manual_pending".equals(latest.getState())) {
                log.error("[DLQ] MANUAL_PENDING businessMessageId:{} queue:{} consumeFailCount:{} — exceeded max consume failures",
                        businessMessageId, originalQueue, latest.getConsumeFailCount());
            } else {
                log.warn("[DLQ] reactivated replayed record businessMessageId:{} queue:{}", businessMessageId, originalQueue);
            }
            return;
        }
        String messageId = businessMessageId + ":dlq:" + System.nanoTime();
        try {
            MqDeadLetter record = new MqDeadLetter();
            record.setMessageId(messageId);
            record.setBusinessMessageId(businessMessageId);
            record.setQueue(originalQueue);
            record.setPayload(payload);
            mqDeadLetterDao.insert(record);
            log.error("[DLQ] persisted dead-letter messageId:{} businessMessageId:{} queue:{}",
                    messageId, businessMessageId, originalQueue);
        } catch (DuplicateKeyException e) {
            int retryReactivate = mqDeadLetterDao.reactivateReplayed(businessMessageId, maxConsumeFailures);
            if (retryReactivate > 0) {
                MqDeadLetter latest = mqDeadLetterDao.queryLatestByBusinessMessageId(businessMessageId);
                if (latest != null && "manual_pending".equals(latest.getState())) {
                    log.error("[DLQ] MANUAL_PENDING businessMessageId:{} queue:{} consumeFailCount:{} — exceeded max consume failures",
                            businessMessageId, originalQueue, latest.getConsumeFailCount());
                } else {
                    log.warn("[DLQ] reactivated after duplicate businessMessageId:{} queue:{}", businessMessageId, originalQueue);
                }
            } else {
                log.warn("[DLQ] duplicate dead-letter ignored messageId:{} queue:{}", messageId, originalQueue);
            }
        } catch (Exception e) {
            log.error("[DLQ] failed to persist dead-letter queue:{} payloadLength:{}", originalQueue, payload.length(), e);
            throw e;
        }
    }

    private void sleepBeforeRequeue() {
        long backoff = Math.max(0L, Math.min(persistFailureBackoffMs, 10_000L));
        if (backoff == 0L) {
            return;
        }
        try {
            Thread.sleep(backoff);
        } catch (InterruptedException interruptedException) {
            Thread.currentThread().interrupt();
        }
    }

    static String resolveBusinessMessageId(String queue, String payload) {
        try {
            JsonNode json = JsonUtils.parseTree(payload);
            if (json != null && json.isObject()) {
                if (json.has("outBusinessNo")) {
                    return queue + ":" + JsonUtils.text(json, "outBusinessNo");
                }
                if (json.has("orderId")) {
                    return queue + ":" + JsonUtils.text(json, "orderId");
                }
                if (json.has("data")) {
                    JsonNode data = json.path("data");
                    if (QUEUE_TASK_PROGRESS.equals(queue) && data.isObject()
                            && StringUtils.isNotBlank(JsonUtils.text(data, "userId"))
                            && StringUtils.isNotBlank(JsonUtils.text(data, "eventType"))
                            && StringUtils.isNotBlank(JsonUtils.text(data, "orderId"))) {
                        String user = JsonUtils.text(data, "userId");
                        String key = user.length() + ":" + user + ":" + JsonUtils.text(data, "eventType") + ":" + JsonUtils.text(data, "orderId");
                        return queue + ":" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                                .digest(key.getBytes(StandardCharsets.UTF_8)));
                    }
                    if (QUEUE_REWARD_GRANT.equals(queue) && data.isObject()
                            && StringUtils.isNotBlank(JsonUtils.text(data, "operationId"))) {
                        return queue + ":" + JsonUtils.text(data, "operationId");
                    }
                    if (data.isObject() && data.has("outBusinessNo")) {
                        return queue + ":" + JsonUtils.text(data, "outBusinessNo");
                    }
                    if (data.isObject() && data.has("orderId")) {
                        return queue + ":" + JsonUtils.text(data, "orderId");
                    }
                }
            }
        } catch (Exception ignored) {
            // 无法从业务字段解析时，继续使用内容哈希。
        }
        return DigestUtils.md5DigestAsHex((queue + ":" + payload).getBytes(StandardCharsets.UTF_8));
    }

    static String resolveUserId(String payload) {
        try {
            JsonNode json = JsonUtils.parseTree(payload);
            if (json == null || !json.isObject()) {
                return null;
            }
            if (json.has("userId")) {
                return JsonUtils.text(json, "userId");
            }
            if (json.has("data")) {
                JsonNode data = json.path("data");
                if (data.isObject() && data.has("userId")) {
                    return JsonUtils.text(data, "userId");
                }
            }
        } catch (Exception ignored) {
            // 无法从载荷中解析用户时，继续返回空值。
        }
        return null;
    }

}
