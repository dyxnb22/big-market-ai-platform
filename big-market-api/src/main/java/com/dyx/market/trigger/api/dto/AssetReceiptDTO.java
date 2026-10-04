package com.dyx.market.trigger.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.io.Serializable;
import java.math.BigDecimal;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class AssetReceiptDTO implements Serializable {
    private static final long serialVersionUID = 1L;
    private String userId;
    private String operationId;
    private String businessNo;
    private String inputHash;
    private String state;
    private BigDecimal reservedCredit;
    private BigDecimal reservedGameCredit;
    private BigDecimal chargedCredit;
    private BigDecimal reservedWalletCredit;
    private BigDecimal reservedEntitlement;
    private BigDecimal chargedEntitlement;
    private BigDecimal chargedGameCredit;
    private String creditOrderId;
    private String keyId;
    private String windowKey;
    private long readyUntil;
    private String reason;
}
