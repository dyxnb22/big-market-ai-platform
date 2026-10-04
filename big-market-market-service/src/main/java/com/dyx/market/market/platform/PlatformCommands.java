package com.dyx.market.market.platform;

import java.math.BigDecimal;

/** HTTP-independent commands for the owner application services. */
public final class PlatformCommands {
    private PlatformCommands() {}
    public record Budget(String budgetId, BigDecimal totalCredit, String state, String evidence) {}
    public record Rule(String taskId, int version, String title, String budgetId, BigDecimal amount, String state) {}
    public record Channel(String channelId, String campaignId, int version, long startsAt, long endsAt, String state) {}
    public record Campaign(String campaignId, long startsAt, long endsAt, int maximumRedemptions, String state, String channelId) {}
    public record Code(String campaignId, String code, String mode) {}
    public record Theme(String themeId, int version, String title, String requirements, long startsAt, long endsAt, int maximumAccepted, String state) {}
    public record Product(String productId, int version, String title, String model, String physicalId,
                          BigDecimal units, BigDecimal priceCredit, int durationDays, int maximumGrants,
                          BigDecimal estimatedCostPerGrant, String currency, BigDecimal estimatedSupplyBudget, String state) {}
    public record Resume(String owner, String objectId, String userId, String evidence) {}
}
