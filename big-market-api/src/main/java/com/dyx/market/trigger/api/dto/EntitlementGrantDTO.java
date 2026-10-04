package com.dyx.market.trigger.api.dto;
import lombok.*;
import java.io.Serializable;
import java.math.BigDecimal;
@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class EntitlementGrantDTO implements Serializable {
    private static final long serialVersionUID=1L;
    private String userId;private String operationId;private String batchId;private String model;private String source;
    private BigDecimal units;private BigDecimal priceCredit;private long notBefore;private long expiresAt;
}
