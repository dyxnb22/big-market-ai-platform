package com.dyx.market.trigger.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.io.Serializable;
import java.math.BigDecimal;

/** Trusted Owner command; HTTP callers cannot choose the user or Key policy. */
@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class AssetReserveRequestDTO implements Serializable {
    private static final long serialVersionUID = 1L;
    private String userId;
    private String operationId;
    private String businessNo;
    private String owner;
    private BigDecimal credit;
    private BigDecimal gameCredit;
    private long acceptedAt;
    private long readyUntil;
    private String keyId;
    private long keyVersion;
    private BigDecimal keySingleLimit;
    private BigDecimal keyDailyLimit;
    private BigDecimal keyTotalLimit;
    private String entitlementModel;
    private boolean useEntitlements;
    private boolean allowCreditFallback;
}
