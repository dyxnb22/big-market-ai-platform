package com.dyx.market.domain.strategy.service.rule.tree.impl;

import com.dyx.market.domain.strategy.model.valobj.RuleLogicCheckTypeVO;
import com.dyx.market.domain.strategy.model.valobj.StrategyAwardStockKeyVO;
import com.dyx.market.domain.strategy.repository.IStrategyRepository;
import com.dyx.market.domain.strategy.service.rule.tree.ILogicTreeNode;
import com.dyx.market.domain.strategy.service.rule.tree.factory.DefaultTreeFactory;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import org.springframework.stereotype.Component;

import java.util.Date;

/** A fallback has finite stock too. Exhaustion rejects the draw before creating an award. */
@Component("rule_finite_fallback")
public class RuleFiniteFallbackLogicTreeNode implements ILogicTreeNode {
    private final IStrategyRepository stocks;
    public RuleFiniteFallbackLogicTreeNode(IStrategyRepository stocks) { this.stocks = stocks; }

    @Override
    public DefaultTreeFactory.TreeActionEntity logic(String userId, Long strategyId, Integer awardId,
                                                     String ruleValue, Date endDateTime, String orderId) {
        int fallback = Integer.parseInt(ruleValue);
        StrategyAwardStockKeyVO reservation = stocks.reserveFallbackAwardStock(strategyId, fallback, endDateTime, orderId);
        if (reservation == null) throw new AppException(ResponseCode.POOL_STOCK_EXHAUSTED.getCode(), "活动奖池名额已用完");
        return DefaultTreeFactory.TreeActionEntity.builder().ruleLogicCheckType(RuleLogicCheckTypeVO.TAKE_OVER)
                .strategyAwardVO(DefaultTreeFactory.StrategyAwardVO.builder().awardId(reservation.getAwardId())
                        .stockReserved(true).stockReservation(reservation).build()).build();
    }
}
