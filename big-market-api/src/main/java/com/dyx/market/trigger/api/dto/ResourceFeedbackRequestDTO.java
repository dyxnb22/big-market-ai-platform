package com.dyx.market.trigger.api.dto;
import lombok.*;
import java.io.Serializable;
@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class ResourceFeedbackRequestDTO implements Serializable {
    private static final long serialVersionUID=1L;
    private String invocationId;private String userId;private String resourceId;private long maximumTokens;private long acceptedAt;
}
