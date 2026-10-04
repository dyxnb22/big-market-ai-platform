package com.dyx.market.domain.award.adapter.port;

/** Only market can turn a persisted pool prize into a budget-backed reward claim. */
public interface IBudgetAwardFulfillmentPort {
    void prepare(String userId, String orderId, Integer awardId);
}
