package com.dyx.market.infrastructure.event;

import com.dyx.market.types.util.JsonUtils;
import com.dyx.market.types.event.BaseEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * @author Fuzhengwei bugstack.cn @小傅哥
 * @description 消息发送
 * @create 2024-03-30 12:40
 */
@Slf4j
@Component
public class EventPublisher {

    private static final long CONFIRM_TIMEOUT_MILLIS = 5000L;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    /** 序列化领域事件并等待 RabbitMQ publisher confirm 后返回。 */
    public void publish(String topic, BaseEvent.EventMessage<?> eventMessage) {
        try {
            String messageJson = JsonUtils.toJSONString(eventMessage);
            publishAndConfirm(topic, messageJson, eventMessage.getId());
            if (log.isDebugEnabled()) log.debug("发送MQ消息 topic:{} message:{}", topic, messageJson);
            log.info("发送MQ消息 topic:{} payloadLength:{}", topic, messageJson.length());
        } catch (Exception e) {
            log.error("发送MQ消息失败 topic:{} message:{}", topic, JsonUtils.toJSONString(eventMessage), e);
            throw e;
        }
    }

    /** 发布没有显式 messageId 的原始 JSON 消息。 */
    public void publish(String topic, String eventMessageJSON){
        publish(topic, eventMessageJSON, null);
    }

    /** 发布原始 JSON 消息，并将 messageId 透传到 RabbitMQ 属性。 */
    public void publish(String topic, String eventMessageJSON, String messageId){
        try {
            publishAndConfirm(topic, eventMessageJSON, messageId);
            if (log.isDebugEnabled()) log.debug("发送MQ消息 topic:{} messageId:{} message:{}", topic, messageId, eventMessageJSON);
            log.info("发送MQ消息 topic:{} messageId:{} payloadLength:{}", topic, messageId, eventMessageJSON.length());
        } catch (Exception e) {
            log.error("发送MQ消息失败 topic:{} message:{}", topic, eventMessageJSON, e);
            throw e;
        }
    }

    /**
     * 使用 RabbitMQ 默认交换机，并将队列名作为路由键发送消息。
     * 只有 Broker 返回 publisher confirm，且 mandatory 路由没有退回消息时，调用方
     * 才能将对应任务标记为完成。
     */
    private void publishAndConfirm(String routingKey, String payload, String messageId) {
        // Confirmation identifies this transport attempt. Redelivery keeps the original
        // business messageId, but must not share an in-flight confirmation future.
        CorrelationData correlationData = new CorrelationData();
        rabbitTemplate.convertAndSend("", routingKey, payload, message -> {
            if (messageId != null && !messageId.isEmpty()) {
                message.getMessageProperties().setMessageId(messageId);
            }
            return message;
        }, correlationData);
        try {
            CorrelationData.Confirm confirm = correlationData.getFuture()
                    .get(CONFIRM_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            if (confirm == null || !confirm.isAck()) {
                throw new IllegalStateException("RabbitMQ publisher confirm rejected: "
                        + (confirm == null ? "null" : confirm.getReason()));
            }
            if (correlationData.getReturned() != null) {
                throw new IllegalStateException("RabbitMQ message was returned as unroutable: "
                        + correlationData.getReturned());
            }
        } catch (Exception e) {
            throw new IllegalStateException("RabbitMQ publish was not durably confirmed", e);
        }
    }

}
