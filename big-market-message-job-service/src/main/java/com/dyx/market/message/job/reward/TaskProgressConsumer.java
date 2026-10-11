package com.dyx.market.message.job.reward;

import com.dyx.market.types.util.JsonUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import com.dyx.market.domain.reward.model.TaskProgressEvent;
import com.dyx.market.trigger.api.IMarketTaskProgressService;
import com.dyx.market.trigger.api.dto.TaskProgressEventDTO;
import com.dyx.market.trigger.api.dto.TaskProgressReceiptResponseDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.event.BaseEvent;
import org.apache.dubbo.config.annotation.DubboReference;
import org.springframework.amqp.rabbit.annotation.Argument;
import org.springframework.amqp.rabbit.annotation.Queue;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/** ACK only a committed owner receipt. Lost RPC replies redeliver the original event. */
@Component
public class TaskProgressConsumer {
    @DubboReference(version = "1.0", check = false, injvm = false, retries = 0)
    private IMarketTaskProgressService market;

    @RabbitListener(queuesToDeclare = @Queue(value = TaskProgressEvent.TOPIC, durable = "true",
            arguments = @Argument(name = "x-dead-letter-exchange", value = "dlx")))
    public void consume(String payload) {
        BaseEvent.EventMessage<TaskProgressEventDTO> envelope = JsonUtils.parseObject(payload,
                new TypeReference<BaseEvent.EventMessage<TaskProgressEventDTO>>() { });
        TaskProgressEventDTO event = envelope == null ? null : envelope.getData();
        if (event == null || envelope.getId() == null || !envelope.getId().equals(event.getEventId())
                || !envelope.getId().matches("[A-Za-z0-9_-]{1,80}") || event.getUserId() == null
                || event.getUserId().isBlank() || event.getOrderId() == null || event.getOrderId().isBlank()
                || !TaskProgressEvent.RAFFLE_DRAW_COMPLETED.equals(event.getEventType()))
            throw new IllegalArgumentException("Invalid task progress envelope");
        Response<TaskProgressReceiptResponseDTO> response = market.accept(event);
        TaskProgressReceiptResponseDTO receipt = response == null ? null : response.getData();
        if (response == null || !ResponseCode.SUCCESS.getCode().equals(response.getCode()) || receipt == null
                || !event.getUserId().equals(receipt.getUserId()) || !event.getEventId().equals(receipt.getEventId())
                || !event.getOrderId().equals(receipt.getOrderId())
                || !("APPLIED".equals(receipt.getState()) || "DUPLICATE".equals(receipt.getState())))
            throw new IllegalStateException("Task progress owner receipt remains unconfirmed");
    }
}
