package com.dyx.market.trigger.listener;

import com.dyx.market.types.util.JsonUtils;
import com.dyx.market.domain.activity.service.IRaffleActivitySkuStockService;
import com.dyx.market.types.event.BaseEvent;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.Argument;
import org.springframework.amqp.rabbit.annotation.Queue;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.Resource;

/**
 * @author Fuzhengwei bugstack.cn @小傅哥
 * @description 活动sku库存耗尽
 * @create 2024-03-30 12:31
 */
@Slf4j
@Component
public class ActivitySkuStockZeroConsumer {

    @Value("${spring.rabbitmq.topic.activity_sku_stock_zero}")
    private String topic;

    @Resource
    private IRaffleActivitySkuStockService skuStock;

    @RabbitListener(queuesToDeclare = @Queue(
            value = "${spring.rabbitmq.topic.activity_sku_stock_zero}",
            arguments = @Argument(name = "x-dead-letter-exchange", value = "dlx")
    ))
    public void listener(String message) {
        try {
            log.info("监听活动sku库存消耗为0消息 topic: {} payloadLength: {}", topic, message.length());
            // 转换对象
            BaseEvent.EventMessage<Long> eventMessage = JsonUtils.parseObject(message, new TypeReference<BaseEvent.EventMessage<Long>>() { });
            Long sku = eventMessage.getData();
            // 更新库存
            skuStock.clearActivitySkuStock(sku);
            // 清空队列
            skuStock.clearQueueValue(sku);
        } catch (Exception e) {
            log.error("监听活动sku库存消耗为0消息，消费失败 topic: {} payloadLength: {}", topic, message.length());
            throw e;
        }
    }

}
