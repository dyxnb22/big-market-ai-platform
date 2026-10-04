package com.dyx.market.trigger.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.io.Serializable;
import java.math.BigDecimal;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class AssetFinishRequestDTO implements Serializable {
    private static final long serialVersionUID = 1L;
    private String userId;
    private String operationId;
    private String inputHash;
    private BigDecimal chargedCredit;
    private BigDecimal chargedGameCredit;
}
