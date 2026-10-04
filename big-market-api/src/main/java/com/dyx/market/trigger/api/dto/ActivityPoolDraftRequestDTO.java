package com.dyx.market.trigger.api.dto;

import lombok.Data;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

@Data
public class ActivityPoolDraftRequestDTO implements Serializable {
    private Long activityId;
    private Long strategyId;
    private Long sku;
    private Integer version;
    private String title;
    private String description;
    private String budgetId;
    private OffsetDateTime displayFrom;
    private OffsetDateTime displayUntil;
    private OffsetDateTime opensAt;
    private OffsetDateTime closesAt;
    private Integer perUserLimit;
    private Integer perDayLimit;
    private Integer fallbackAwardId;
    private BigDecimal entryCredit;
    private List<Prize> prizes;

    @Data
    public static class Prize implements Serializable {
        private Integer awardId;
        private String title;
        private Integer stock;
        private Integer minimumCredit;
        private Integer maximumCredit;
        private BigDecimal probability;
    }
}
