package com.dyx.market.trigger.api.dto;
import lombok.*;
import java.io.Serializable;
import java.math.BigDecimal;
@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class EntitlementBatchDTO implements Serializable {
    private static final long serialVersionUID=1L;
    private String batchId;private String model;private String source;private BigDecimal total;private BigDecimal available;
    private BigDecimal held;private BigDecimal used;private BigDecimal expired;private long notBefore;private long expiresAt;
}
