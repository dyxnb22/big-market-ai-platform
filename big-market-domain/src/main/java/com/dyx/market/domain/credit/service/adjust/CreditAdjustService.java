package com.dyx.market.domain.credit.service.adjust;

import com.dyx.market.domain.credit.event.CreditAdjustSuccessMessageEvent;
import com.dyx.market.domain.credit.model.aggregate.TradeAggregate;
import com.dyx.market.domain.credit.model.entity.CreditAccountEntity;
import com.dyx.market.domain.credit.model.entity.CreditOrderEntity;
import com.dyx.market.domain.credit.model.entity.CreditOrderLogEntity;
import com.dyx.market.domain.credit.model.entity.TaskEntity;
import com.dyx.market.domain.credit.model.entity.TradeEntity;
import com.dyx.market.domain.credit.model.valobj.TradeTypeVO;
import com.dyx.market.domain.credit.repository.ICreditRepository;
import com.dyx.market.domain.credit.service.ICreditAdjustService;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.event.BaseEvent;
import com.dyx.market.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.util.List;

/**
 * @author Fuzhengwei bugstack.cn @小傅哥
 * @description 积分调额服务【正逆向，增减积分】
 * @create 2024-06-01 09:36
 */
@Slf4j
@Service
public class CreditAdjustService implements ICreditAdjustService {

    @Resource
    private ICreditRepository creditRepository;
    @Resource
    private CreditAdjustSuccessMessageEvent creditAdjustSuccessMessageEvent;

    @Override
    public String createOrder(TradeEntity tradeEntity) {
        validateTrade(tradeEntity);
        log.info("创建账户积分额度订单开始 userId:{} tradeName:{} amount:{}", tradeEntity.getUserId(), tradeEntity.getTradeName(), tradeEntity.getAmount());
        // 0. 判断处理，逆向交易，扣减积分，需要查询账户是否存在以及积分额度是否充足
        if (TradeTypeVO.REVERSE.equals(tradeEntity.getTradeType())) {
            CreditAccountEntity creditAccountEntity = creditRepository.queryUserCreditAccount(tradeEntity.getUserId());
            if (null == creditAccountEntity) {
                throw new AppException(ResponseCode.USER_CREDIT_ACCOUNT_NO_AVAILABLE_AMOUNT.getCode(), "积分账户不存在");
            }
            java.math.BigDecimal requiredAmount = tradeEntity.getAmount().abs();
            if (creditAccountEntity.getAdjustAmount().compareTo(requiredAmount) < 0) {
                throw new AppException(ResponseCode.USER_CREDIT_ACCOUNT_NO_AVAILABLE_AMOUNT.getCode(),
                    "积分不足（当前 " + creditAccountEntity.getAdjustAmount() + "，需要 " + requiredAmount + " 积分）");
            }
        }

        // 1. 创建账户积分实体
        CreditAccountEntity creditAccountEntity = TradeAggregate.createCreditAccountEntity(
                tradeEntity.getUserId(),
                tradeEntity.getAmount());

        // 2. 创建账户订单实体
        CreditOrderEntity creditOrderEntity = TradeAggregate.createCreditOrderEntity(
                tradeEntity.getUserId(),
                tradeEntity.getTradeName(),
                tradeEntity.getTradeType(),
                tradeEntity.getAmount(),
                tradeEntity.getOutBusinessNo());

        // 3. 构建消息任务对象
        CreditAdjustSuccessMessageEvent.CreditAdjustSuccessMessage creditAdjustSuccessMessage = new CreditAdjustSuccessMessageEvent.CreditAdjustSuccessMessage();
        creditAdjustSuccessMessage.setUserId(tradeEntity.getUserId());
        creditAdjustSuccessMessage.setOrderId(creditOrderEntity.getOrderId());
        creditAdjustSuccessMessage.setAmount(tradeEntity.getAmount());
        creditAdjustSuccessMessage.setOutBusinessNo(tradeEntity.getOutBusinessNo());
        BaseEvent.EventMessage<CreditAdjustSuccessMessageEvent.CreditAdjustSuccessMessage> creditAdjustSuccessMessageEventMessage = creditAdjustSuccessMessageEvent.buildEventMessage(creditAdjustSuccessMessage);

        TaskEntity taskEntity = TradeAggregate.createTaskEntity(tradeEntity.getUserId(), creditAdjustSuccessMessageEvent.topic(), creditAdjustSuccessMessageEventMessage.getId(), creditAdjustSuccessMessageEventMessage);

        // 4. 构建交易聚合对象
        TradeAggregate tradeAggregate = TradeAggregate.builder()
                .userId(tradeEntity.getUserId())
                .creditAccountEntity(creditAccountEntity)
                .creditOrderEntity(creditOrderEntity)
                .taskEntity(taskEntity)
                .grantCommand(tradeEntity.getGrantCommand())
                .build();

        // 5. 保存积分交易订单
        creditRepository.saveUserCreditTradeOrder(tradeAggregate);
        log.info("创建账户积分额度订单完成 userId:{} orderId:{}", tradeEntity.getUserId(), creditOrderEntity.getOrderId());

        return creditOrderEntity.getOrderId();
    }

    @Override
    public CreditAccountEntity queryUserCreditAccount(String userId) {
        return creditRepository.queryUserCreditAccount(userId);
    }

    @Override
    public List<CreditOrderLogEntity> queryUserCreditOrders(String userId, int limit) {
        return creditRepository.queryUserCreditOrders(userId, limit);
    }

    private void validateTrade(TradeEntity tradeEntity) {
        if (tradeEntity == null || tradeEntity.getUserId() == null || tradeEntity.getUserId().trim().isEmpty()
                || tradeEntity.getTradeName() == null || tradeEntity.getTradeType() == null
                || tradeEntity.getAmount() == null || tradeEntity.getAmount().signum() == 0
                || tradeEntity.getOutBusinessNo() == null || tradeEntity.getOutBusinessNo().trim().isEmpty()) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), ResponseCode.ILLEGAL_PARAMETER.getInfo());
        }
        if (TradeTypeVO.FORWARD.equals(tradeEntity.getTradeType()) && tradeEntity.getAmount().signum() <= 0) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), "正向积分交易金额必须为正数");
        }
        if (TradeTypeVO.REVERSE.equals(tradeEntity.getTradeType()) && tradeEntity.getAmount().signum() >= 0) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), "逆向积分交易金额必须为负数");
        }
        if (tradeEntity.getGrantCommand() != null && !TradeTypeVO.FORWARD.equals(tradeEntity.getTradeType())) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), "奖励操作仅支持正向授予");
        }
    }

}
