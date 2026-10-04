package com.dyx.market.domain.award.service.distribute.impl;

import com.dyx.market.domain.award.adapter.port.IBudgetAwardFulfillmentPort;
import com.dyx.market.domain.award.model.entity.DistributeAwardEntity;
import com.dyx.market.domain.award.service.distribute.IDistributeAward;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Uses send_award as the durable handoff; account credit is dispatched by reward_grant. */
@Component("budget_credit")
public class BudgetCreditAward implements IDistributeAward {
    @Autowired(required = false)
    private IBudgetAwardFulfillmentPort fulfillment;

    @Override
    public void giveOutPrizes(DistributeAwardEntity award) {
        if (fulfillment == null) throw new IllegalStateException("Pool reward fulfillment unavailable");
        fulfillment.prepare(award.getUserId(), award.getOrderId(), award.getAwardId());
    }
}
