package com.dyx.market.trigger.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.io.Serializable;
import java.math.BigDecimal;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class AssetBalanceDTO implements Serializable {
    private static final long serialVersionUID = 1L;
    private BigDecimal availableCredit;
    private BigDecimal reservedCredit;
    private BigDecimal availableGameCredit;
    private BigDecimal reservedGameCredit;
}
