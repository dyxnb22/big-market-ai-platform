package com.dyx.market.chatbot.billing;

import com.dyx.market.types.util.JsonUtils;
import com.dyx.market.chatbot.support.ChatTokenUserSupport;
import com.dyx.market.trigger.api.dto.ChatUsageBillPageResponseDTO;
import com.dyx.market.trigger.api.dto.ChatUsageBillResponseDTO;
import com.dyx.market.trigger.api.dto.ChatbotAskResponseDTO;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;

/** 账单读模型连接原会话状态，退款 Job 推进后无需复制一份退款状态。 */
@Service
public class ChatUsageBillService {
    private final ChatInvocationRepository repository;
    private final ChatTokenUserSupport tokenSupport;

    public ChatUsageBillService(ChatInvocationRepository repository, ChatTokenUserSupport tokenSupport) {
        this.repository = repository;
        this.tokenSupport = tokenSupport;
    }

    public ChatUsageBillPageResponseDTO list(String token, int limit, Long beforeId) {
        String userId = requireUser(token);
        if (limit < 1 || limit > 50 || (beforeId != null && beforeId <= 0)) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), "账单分页参数非法");
        }
        List<ChatInvocation> rows = repository.list(userId, beforeId, limit + 1);
        boolean hasMore = rows.size() > limit;
        List<ChatInvocation> page = hasMore ? rows.subList(0, limit) : rows;
        return ChatUsageBillPageResponseDTO.builder()
                .items(page.stream().map(this::toBill).toList())
                .nextCursor(hasMore ? page.get(page.size() - 1).getId() : null)
                .build();
    }

    public ChatUsageBillResponseDTO detail(String token, String invocationId) {
        String userId = requireUser(token);
        if (StringUtils.isBlank(invocationId) || invocationId.length() > 32) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), "调用编号非法");
        }
        return requireBill(repository.findByInvocation(userId, invocationId));
    }

    public ChatUsageBillResponseDTO byRequest(String token, String requestId) {
        String userId = requireUser(token);
        if (StringUtils.isBlank(requestId) || requestId.length() > 128) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), "请求编号非法");
        }
        return requireBill(repository.findByRequest(userId, requestId));
    }

    public ChatbotAskResponseDTO result(String token, String invocationId) {
        String userId = requireUser(token);
        if (StringUtils.isBlank(invocationId) || invocationId.length() > 32) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), "调用编号非法");
        }
        ChatInvocation invocation = repository.findByInvocation(userId, invocationId);
        if (invocation == null || !ChatInvocation.SUCCEEDED.equals(invocation.getState())) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), "当前调用尚无可查询的成功结果");
        }
        if (StringUtils.isBlank(invocation.getResponseJson())) {
            throw new AppException(ResponseCode.UN_ERROR.getCode(), "结果已过保留期，原账单仍保留");
        }
        return JsonUtils.parseObject(invocation.getResponseJson(), ChatbotAskResponseDTO.class);
    }

    private ChatUsageBillResponseDTO requireBill(ChatInvocation invocation) {
        if (invocation == null) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), "未找到当前用户的调用账单");
        }
        return toBill(invocation);
    }

    private String requireUser(String token) {
        String userId = tokenSupport.resolveUserId(token);
        if (StringUtils.isBlank(userId)) {
            throw new AppException(ResponseCode.Login.TOKEN_ERROR.getCode(), ResponseCode.Login.TOKEN_ERROR.getInfo());
        }
        return userId;
    }

    private ChatUsageBillResponseDTO toBill(ChatInvocation invocation) {
        BigDecimal charged = null;
        BigDecimal refunded = null;
        String billingState;
        boolean free = invocation.getQuotedCredit() != null && invocation.getQuotedCredit().signum() == 0;
        boolean deducted = "deducted".equals(invocation.getDeductState());
        if (free) {
            billingState = "free";
            charged = BigDecimal.ZERO;
            refunded = BigDecimal.ZERO;
        } else if (deducted) {
            charged = invocation.getDeductAmount() == null ? null : BigDecimal.valueOf(invocation.getDeductAmount());
            if ("refunded".equals(invocation.getRefundState())) {
                billingState = "refunded";
                refunded = charged;
            } else if ("manual_pending".equals(invocation.getRefundState())) {
                billingState = "manual_pending";
            } else if ("pending".equals(invocation.getRefundState())
                    || "refunding".equals(invocation.getRefundState())
                    || ChatInvocation.FAILED.equals(invocation.getState())) {
                billingState = "refund_pending";
            } else {
                billingState = ChatInvocation.SUCCEEDED.equals(invocation.getState()) ? "settled" : "charged";
                refunded = BigDecimal.ZERO;
            }
        } else if ("failed".equals(invocation.getDeductState())
                || ChatInvocation.REJECTED.equals(invocation.getState())) {
            billingState = "rejected";
            charged = BigDecimal.ZERO;
            refunded = BigDecimal.ZERO;
        } else if ("manual_pending".equals(invocation.getDeductState())) {
            billingState = "manual_pending";
        } else {
            billingState = "charge_pending";
        }
        return ChatUsageBillResponseDTO.builder()
                .invocationId(invocation.getInvocationId()).requestId(invocation.getRequestId())
                .provider(invocation.getProvider()).model(invocation.getModel())
                .priceMode("fixed").priceVersion(invocation.getPriceVersion())
                .quotedCredit(invocation.getQuotedCredit()).invocationState(invocation.getState())
                .billingState(billingState).chargedCredit(charged).refundedCredit(refunded)
                .netCredit(charged == null || refunded == null ? null : charged.subtract(refunded))
                .debitBusinessNo(free ? null : "chat_" + invocation.getUserId() + "_" + invocation.getRequestId())
                .refundBusinessNo(free ? null : "chat_refund_" + invocation.getUserId() + "_" + invocation.getRequestId())
                .message(invocation.getErrorMessage())
                .createTime(invocation.getCreateTime()).updateTime(invocation.getUpdateTime())
                .build();
    }
}
