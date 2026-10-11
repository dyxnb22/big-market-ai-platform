package com.dyx.market.message.job.reward;

import com.dyx.market.types.util.JsonUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import com.dyx.market.domain.reward.model.RewardGrantMessage;
import com.dyx.market.trigger.api.IAccountRewardGrantService;
import com.dyx.market.trigger.api.IMarketRewardFulfillmentService;
import com.dyx.market.trigger.api.dto.CreditRewardGrantReceiptResponseDTO;
import com.dyx.market.trigger.api.dto.CreditRewardGrantRequestDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.event.BaseEvent;
import org.apache.dubbo.config.annotation.DubboReference;
import org.springframework.amqp.rabbit.annotation.Argument;
import org.springframework.amqp.rabbit.annotation.Queue;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/** 重复消息只接续原操作；外层成功码、INDEX_DUP 或 RPC 超时均不能代替授予终态。 */
@Component
public class RewardGrantConsumer {
    @DubboReference(version = "1.0", check = false, injvm = false, retries = 0)
    private IAccountRewardGrantService account;
    @DubboReference(version = "1.0", check = false, injvm = false, retries = 0)
    private IMarketRewardFulfillmentService market;

    @RabbitListener(queuesToDeclare = @Queue(value = RewardGrantMessage.TOPIC, durable = "true",
            arguments = @Argument(name = "x-dead-letter-exchange", value = "dlx")))
    public void consume(String payload) {
        BaseEvent.EventMessage<RewardGrantMessage> event = JsonUtils.parseObject(payload,
                new TypeReference<BaseEvent.EventMessage<RewardGrantMessage>>() { });
        RewardGrantMessage message = event == null ? null : event.getData();
        if (message == null || message.getUserId() == null || message.getUserId().isBlank()
                || message.getClaimId() == null || !message.getClaimId().matches("[a-f0-9]{32}")
                || message.getOperationId() == null || message.getOperationId().length() > 64
                || !message.getOperationId().matches(message.getClaimId() + ":[1-9][0-9]*"))
            throw new IllegalArgumentException("Invalid reward grant envelope");
        CreditRewardGrantReceiptResponseDTO receipt = require(account.query(message.getUserId(), message.getOperationId()));
        if ("NOT_FOUND".equals(receipt.getState())) {
            CreditRewardGrantRequestDTO command = require(market.prepareGrant(
                    message.getUserId(), message.getClaimId(), message.getOperationId()));
            receipt = require(account.grant(command));
        }
        if (!"SUCCESS".equals(receipt.getState()) && !"REJECTED".equals(receipt.getState()))
            throw new IllegalStateException("Reward grant outcome remains unknown");
        if (!Boolean.TRUE.equals(require(market.confirm(message.getUserId(), message.getClaimId(), message.getOperationId()))))
            throw new IllegalStateException("Reward claim confirmation remains unknown");
    }

    private static <T> T require(Response<T> response) {
        if (response == null || !ResponseCode.SUCCESS.getCode().equals(response.getCode()) || response.getData() == null)
            throw new IllegalStateException("Reward RPC outcome is inconclusive");
        return response.getData();
    }
}
