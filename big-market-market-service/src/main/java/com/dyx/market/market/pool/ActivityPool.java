package com.dyx.market.market.pool;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Date;

public record ActivityPool(String poolId, long activityId, long strategyId, long sku, int version,
                           String title, String description, String budgetId, String state,
                           LocalDateTime displayFrom, LocalDateTime displayUntil,
                           LocalDateTime opensAt, LocalDateTime closesAt, int perUserLimit, int perDayLimit,
                           int fallbackAwardId, BigDecimal entryCredit, BigDecimal maximumCredit,
                           BigDecimal heldCredit, BigDecimal usedCredit) {
    public record Prize(int awardId, String title, int stock, int allocated, int minimumCredit,
                        int maximumCredit, BigDecimal probability, int sort) {}
    public record Ticket(String userId, String requestId, String orderId, String poolId, String claimId,
                         long activityId, long strategyId, Date orderTime, Date endTime,
                         String state, Integer awardId, String awardTitle, Integer awardSort,
                         BigDecimal amount, BigDecimal upperAmount, Long stockSurplus, int recoveryCount) {}
}
