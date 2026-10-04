package com.dyx.market.trigger.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Set;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class ApiKeyPolicyDTO implements Serializable {
    private static final long serialVersionUID = 1L;
    private String keyId;
    private String userId;
    private String prefix;
    private String label;
    private String state;
    private long version;
    private long expiresAt;
    private Set<String> permissions;
    private Set<String> models;
    private BigDecimal singleLimit;
    private BigDecimal dailyLimit;
    private BigDecimal totalLimit;
}
