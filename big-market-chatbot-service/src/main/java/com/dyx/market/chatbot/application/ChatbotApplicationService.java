package com.dyx.market.chatbot.application;

import com.dyx.market.types.util.JsonUtils;
import com.dyx.market.chatbot.client.MarketCreditGatewayClient;
import com.dyx.market.chatbot.billing.ChatInvocation;
import com.dyx.market.chatbot.billing.ChatInvocationRepository;
import com.dyx.market.chatbot.support.ChatTokenUserSupport;
import com.dyx.market.infrastructure.adapter.repository.ChatCreditSessionSupport;
import com.dyx.market.infrastructure.adapter.repository.ChatRequestIdempotencySupport;
import com.dyx.market.management.config.PlatformConfigService;
import com.dyx.market.trigger.api.dto.ChatbotAskRequestDTO;
import com.dyx.market.trigger.api.dto.ChatbotAskResponseDTO;
import com.dyx.market.trigger.api.dto.ChatbotPricingResponseDTO;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import com.dyx.market.chatbot.provider.AiProviderAdapter;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * AI Chatbot 应用服务：积分扣减、调用 AI 提供商、失败退还。
 *
 * <p>支持 DeepSeek 远程调用与本地兜底回复；开关与计费配置由 {@link PlatformConfigService} 动态下发。</p>
 */
@Slf4j
@Service
public class ChatbotApplicationService {

    private static final String CONFIG_NS_CHATBOT = "chatbot";
    private static final String PROVIDER_DEEPSEEK = "deepseek";
    private static final String DEFAULT_PROVIDER = "local";
    private static final String DEFAULT_API_KEY = "";
    private static final String DEFAULT_BASE_URL = "https://api.deepseek.com";
    private static final String DEFAULT_MODEL = "deepseek-chat";
    private static final int MAX_MESSAGE_LENGTH = 4000;
    private static final int MAX_REQUEST_ID_LENGTH = 128;
    /** 本地固定回复是免费的学习兜底；只有配置了远程提供商时才允许计费。 */
    private static final int DEFAULT_COST_PER_ASK = 0;

    @Resource
    private PlatformConfigService platformConfigService;
    @Resource
    private MarketCreditGatewayClient marketCreditGatewayClient;
    @Resource
    private ChatCreditSessionSupport chatCreditSessionSupport;
    @Resource
    private ChatRequestIdempotencySupport chatRequestIdempotencySupport;
    @Resource
    private ChatTokenUserSupport chatTokenUserSupport;
    @Resource
    private ChatInvocationRepository chatInvocationRepository;
    @Resource
    private AiProviderAdapter aiProviderAdapter;

    /** 部署时固定的远程主机白名单；Nacos 可以选择提供商，但不能动态增加主机。 */
    @org.springframework.beans.factory.annotation.Value("${chatbot.remote.allowed-hosts:api.deepseek.com}")
    private String allowedRemoteHosts;

    /** 迁移后启用持久去重；部署配置可在迁移前保持旧路径。 */
    @org.springframework.beans.factory.annotation.Value("${chatbot.billing.enabled:true}")
    private boolean durableBillingEnabled;

    /** 与 ask 使用同一配置快照和有效价格规则；不读取账户、不创建账单或暴露提供商凭证。 */
    public ChatbotPricingResponseDTO pricing() {
        ChatbotRuntimeConfig config = ChatbotRuntimeConfig.from(
                platformConfigService.snapshotValues(CONFIG_NS_CHATBOT));
        boolean remote = isChargeableRemoteProvider(config);
        int cost = remote ? parseCostConfig(config.costPerAsk) : 0;
        boolean available = config.enabled && (cost == 0 || durableBillingEnabled);
        if (remote) {
            try {
                validateRemoteBaseUrl(config.baseUrl);
            } catch (AppException e) {
                available = false;
            }
        }
        return ChatbotPricingResponseDTO.builder()
                .available(available)
                .replyMode(remote ? "remote" : "local")
                .model(remote ? config.model : DEFAULT_PROVIDER)
                .priceMode("fixed")
                .quotedCredit(BigDecimal.valueOf(cost))
                .build();
    }

    /**
     * AI 对话主流程：校验开关与参数 → 扣减积分 → 调用 AI → 返回回答。
     * <p>AI 调用失败时按 requestId 退还已扣积分；退款 HTTP 失败则标记 pending 由补偿 Job 处理。</p>
     */
    public ChatbotAskResponseDTO ask(ChatbotAskRequestDTO request, String token) {
        validateAskRequest(request);
        ChatbotRuntimeConfig runtimeConfig = ChatbotRuntimeConfig.from(
                platformConfigService.snapshotValues(CONFIG_NS_CHATBOT));
        String authenticatedUser = chatTokenUserSupport.resolveUserId(token);
        if (StringUtils.isNotBlank(token) && StringUtils.isBlank(authenticatedUser)) {
            throw new AppException(ResponseCode.Login.TOKEN_ERROR.getCode(), "登录已失效，请重新登录");
        }
        if (!runtimeConfig.enabled) {
            return disabledOrReplayResponse(request, authenticatedUser, token);
        }

        int configuredCost = parseCostConfig(runtimeConfig.costPerAsk);
        int effectiveCost = isChargeableRemoteProvider(runtimeConfig) ? configuredCost : 0;
        if (effectiveCost > 0 && StringUtils.isBlank(token)) {
            throw new AppException(ResponseCode.Login.TOKEN_ERROR.getCode(), ResponseCode.Login.TOKEN_ERROR.getInfo());
        }
        String userId = resolveUserIdForAsk(token, effectiveCost, authenticatedUser);
        String requestId = StringUtils.isBlank(request.getRequestId())
                ? com.dyx.market.chatbot.support.ChatRequestIds.generate() : request.getRequestId();
        request.setRequestId(requestId);

        if (durableBillingEnabled && !"__anonymous__".equals(userId)) {
            return askDurable(request, token, userId, runtimeConfig, effectiveCost);
        }
        if (!durableBillingEnabled && effectiveCost > 0) {
            throw new AppException(ResponseCode.UN_ERROR.getCode(), "持久账单尚未启用，暂时不能接受积分付费调用");
        }
        return executeRedisIdempotentAsk(request, token, userId, requestId, runtimeConfig, effectiveCost);
    }

    /** 入参与长度护栏；业务键长度限制由各持久化路径单独校验。 */
    private void validateAskRequest(ChatbotAskRequestDTO request) {
        if (null == request || StringUtils.isBlank(request.getMessage())
                || StringUtils.length(request.getMessage()) > MAX_MESSAGE_LENGTH
                || StringUtils.length(request.getRequestId()) > MAX_REQUEST_ID_LENGTH) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), ResponseCode.ILLEGAL_PARAMETER.getInfo());
        }
    }

    /** 关闭态：登录用户的历史请求可按持久化记录重放；其余直接回复停用文案。 */
    private ChatbotAskResponseDTO disabledOrReplayResponse(ChatbotAskRequestDTO request,
                                                           String authenticatedUser, String token) {
        if (durableBillingEnabled && StringUtils.isNotBlank(authenticatedUser)
                && StringUtils.isNotBlank(request.getRequestId())) {
            ChatInvocation existing = chatInvocationRepository.findByRequest(authenticatedUser, request.getRequestId());
            if (existing != null) {
                validateRequestHash(existing, request);
                return replayInvocation(existing);
            }
        }
        return disabledResponse(token);
    }

    /** 持久账单关闭（或匿名调用）时的 Redis 幂等执行路径。 */
    private ChatbotAskResponseDTO executeRedisIdempotentAsk(ChatbotAskRequestDTO request, String token,
                                                            String userId, String requestId,
                                                            ChatbotRuntimeConfig runtimeConfig, int effectiveCost) {
        ChatRequestIdempotencySupport.CachedChatResponse cached =
                chatRequestIdempotencySupport.findCompleted(userId, requestId);
        if (cached != null) {
            return replayFromCache(cached);
        }
        if (!chatRequestIdempotencySupport.tryMarkProcessing(userId, requestId)) {
            cached = chatRequestIdempotencySupport.findCompleted(userId, requestId);
            if (cached != null) {
                return replayFromCache(cached);
            }
            throw new AppException(ResponseCode.UN_ERROR.getCode(), "同 requestId 请求处理中，请稍后重试");
        }

        try {
            CreditDeductionResult creditResult;
            try {
                creditResult = applyCreditDeduction(token, effectiveCost, requestId);
            } catch (Exception e) {
                chatRequestIdempotencySupport.clearProcessing(userId, requestId);
                throw e;
            }

            try {
                String answer = PROVIDER_DEEPSEEK.equalsIgnoreCase(runtimeConfig.provider)
                        && StringUtils.isNotBlank(runtimeConfig.apiKey)
                        ? callDeepSeek(request.getMessage(), runtimeConfig.apiKey,
                                runtimeConfig.baseUrl, runtimeConfig.model)
                        : localFallback(request.getMessage());
                ChatbotAskResponseDTO responseDto = ChatbotAskResponseDTO.builder()
                        .intent("chat")
                        .toolName(PROVIDER_DEEPSEEK.equalsIgnoreCase(runtimeConfig.provider) ? PROVIDER_DEEPSEEK : "local")
                        .success(true)
                        .answer(answer)
                        .creditDeducted(creditResult.deducted)
                        .creditBalance(creditResult.balance)
                        .build();
                chatRequestIdempotencySupport.complete(userId, requestId, ChatRequestIdempotencySupport.CachedChatResponse.builder()
                        .answer(answer)
                        .toolName(responseDto.getToolName())
                        .success(true)
                        .creditDeducted(creditResult.deducted)
                        .creditBalance(creditResult.balance)
                        .build());
                return responseDto;
            } catch (Exception e) {
                log.error("AI call failed after credit deduction, refunding requestId:{}", creditResult.requestId, e);
                String failureAnswer = handleRefundAfterAiFailure(token, creditResult.requestId, userId);
                String errorCode = ResponseCode.UN_ERROR.getCode();
                chatRequestIdempotencySupport.complete(userId, requestId, ChatRequestIdempotencySupport.CachedChatResponse.builder()
                        .answer(failureAnswer)
                        .toolName(PROVIDER_DEEPSEEK.equalsIgnoreCase(runtimeConfig.provider) ? PROVIDER_DEEPSEEK : "local")
                        .success(false)
                        .creditDeducted(creditResult.deducted)
                        .creditBalance(creditResult.balance)
                        .errorCode(errorCode)
                        .errorMessage(failureAnswer)
                        .build());
                throw new AppException(errorCode, failureAnswer);
            }
        } catch (AppException e) {
            throw e;
        } catch (Exception e) {
            chatRequestIdempotencySupport.clearProcessing(userId, requestId);
            throw e;
        }
    }

    /** 登录用户的 SQL 执行权先于扣费；不因缓存／进程失效重发未知上游请求。 */
    private ChatbotAskResponseDTO askDurable(ChatbotAskRequestDTO request, String token, String userId,
                                             ChatbotRuntimeConfig config, int currentCost) {
        String requestId = request.getRequestId();
        ChatInvocation invocation = chatInvocationRepository.findByRequest(userId, requestId);
        if (invocation == null) {
            invocation = createInvocation(request, userId, requestId, config, currentCost);
        }
        validateRequestHash(invocation, request);
        if (invocation.isTerminal()) {
            return replayInvocation(invocation);
        }

        if (ChatInvocation.CREATED.equals(invocation.getState())
                || ChatInvocation.LEGACY_PENDING.equals(invocation.getState())) {
            Optional<ChatbotAskResponseDTO> legacyReplay = resolveLegacyImportOrPending(userId, requestId, invocation);
            if (legacyReplay.isPresent()) {
                return legacyReplay.get();
            }
        } else {
            throw pendingInvocation();
        }

        boolean remote = PROVIDER_DEEPSEEK.equals(invocation.getProvider());
        if (remote && (!PROVIDER_DEEPSEEK.equalsIgnoreCase(config.provider) || StringUtils.isBlank(config.apiKey))) {
            rejectInvocation(invocation, ChatInvocation.CREATED, ResponseCode.UN_ERROR.getCode(),
                    "原请求的模型凭证暂不可用，本次未发起扣费");
        }
        if (remote) {
            // 旧快照也须符合当前部署白名单；白名单不靠 Nacos 扩大。
            validateRemoteBaseUrl(invocation.getBaseUrl());
        }
        int cost = invocation.getQuotedCredit().intValueExact();
        String claimedState = cost > 0 ? ChatInvocation.DEDUCTING : ChatInvocation.CALLING;
        if (!chatInvocationRepository.transition(invocation, ChatInvocation.CREATED, claimedState)) {
            return replayInvocation(chatInvocationRepository.findByRequest(userId, requestId));
        }

        BigDecimal balance = deductForInvocation(token, invocation, requestId, cost);
        String answer = invokeModelForInvocation(request, token, invocation, config, remote, cost, userId);
        ChatbotAskResponseDTO response = ChatbotAskResponseDTO.builder()
                .intent("chat").toolName(invocation.getProvider()).success(true).answer(answer)
                .creditDeducted(BigDecimal.valueOf(cost)).creditBalance(balance)
                .requestId(requestId).invocationId(invocation.getInvocationId())
                .invocationState(ChatInvocation.SUCCEEDED).build();
        // 写结果失败时保持 CALLING 等待核验，不能把持久化异常当作模型失败而退款。
        if (!chatInvocationRepository.complete(invocation, ChatInvocation.CALLING, ChatInvocation.SUCCEEDED,
                JsonUtils.toJSONString(response), null, null)) {
            throw pendingInvocation();
        }
        return response;
    }

    /** 首次到达的请求：校验业务键长度后按配置快照登记调用凭据与报价。 */
    private ChatInvocation createInvocation(ChatbotAskRequestDTO request, String userId, String requestId,
                                            ChatbotRuntimeConfig config, int currentCost) {
        boolean remote = isChargeableRemoteProvider(config);
        if (currentCost > 0 && (userId.length() > 32 || requestId.length() > 64
                || ("chat_refund_" + userId + "_" + requestId).length() > 64)) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), "请求编号超过当前积分业务键长度限制");
        }
        String provider = remote ? PROVIDER_DEEPSEEK : DEFAULT_PROVIDER;
        String model = remote ? config.model : DEFAULT_PROVIDER;
        String baseUrl = remote ? validateRemoteBaseUrl(config.baseUrl) : null;
        return chatInvocationRepository.createOrFind(ChatInvocation.builder()
                .invocationId(UUID.randomUUID().toString().replace("-", ""))
                .userId(userId).requestId(requestId).requestHash(requestHash(request))
                .provider(provider).model(model).baseUrl(baseUrl)
                .priceVersion(digest(JsonUtils.toJSONString(Arrays.asList(provider, model, baseUrl, currentCost))))
                .quotedCredit(BigDecimal.valueOf(currentCost)).build());
    }

    /** 遗留幂等结果可导入则返回重放响应；LEGACY_PENDING 或未知扣费状态一律按待确认拒绝。 */
    private Optional<ChatbotAskResponseDTO> resolveLegacyImportOrPending(String userId, String requestId,
                                                                         ChatInvocation invocation) {
        ChatRequestIdempotencySupport.CachedChatResponse legacy =
                chatRequestIdempotencySupport.findCompleted(userId, requestId);
        if (legacy != null) {
            importLegacyResult(invocation, legacy);
            return Optional.of(replayInvocation(chatInvocationRepository.findByRequest(userId, requestId)));
        }
        if (ChatInvocation.LEGACY_PENDING.equals(invocation.getState())) {
            throw pendingInvocation();
        }
        if (invocation.getDeductState() != null || chatRequestIdempotencySupport.hasRequest(userId, requestId)) {
            BigDecimal knownCredit = invocation.getDeductAmount() == null
                    ? null : BigDecimal.valueOf(invocation.getDeductAmount());
            chatInvocationRepository.importLegacy(invocation, ChatInvocation.CREATED,
                    ChatInvocation.LEGACY_PENDING, knownCredit, null, null,
                    "历史请求尚未确认结果，请查看账单；不会重复调用模型");
            throw pendingInvocation();
        }
        return Optional.empty();
    }

    /** 扣费阶段：确认余额→扣款→DEDUCTED/CALLING 状态推进；免费调用仅查询余额。 */
    private BigDecimal deductForInvocation(String token, ChatInvocation invocation, String requestId, int cost) {
        BigDecimal balance;
        if (cost > 0) {
            try {
                balance = marketCreditGatewayClient.fetchCreditBalance(token);
            } catch (Exception e) {
                rejectInvocation(invocation, ChatInvocation.DEDUCTING, ResponseCode.UN_ERROR.getCode(),
                        "积分余额暂时无法确认，本次未发起扣费");
                throw new AppException(ResponseCode.UN_ERROR.getCode(), "积分余额暂时无法确认，本次未发起扣费");
            }
            if (balance.compareTo(BigDecimal.valueOf(cost)) < 0) {
                rejectInvocation(invocation, ChatInvocation.DEDUCTING,
                        ResponseCode.USER_CREDIT_ACCOUNT_NO_AVAILABLE_AMOUNT.getCode(), "积分不足，未发起本次调用");
            }
            try {
                balance = marketCreditGatewayClient.deductCredit(token, cost, requestId);
            } catch (AppException e) {
                if (ResponseCode.ILLEGAL_PARAMETER.getCode().equals(e.getCode())
                        || ResponseCode.USER_CREDIT_ACCOUNT_NO_AVAILABLE_AMOUNT.getCode().equals(e.getCode())
                        || ResponseCode.Login.TOKEN_ERROR.getCode().equals(e.getCode())) {
                    rejectInvocation(invocation, ChatInvocation.DEDUCTING, e.getCode(), e.getInfo());
                }
                throw new AppException(ResponseCode.UN_ERROR.getCode(), "本次扣费结果待确认，请在用量账单中查看状态");
            } catch (Exception e) {
                log.warn("Chat debit result needs confirmation invocationId:{}", invocation.getInvocationId());
                throw new AppException(ResponseCode.UN_ERROR.getCode(), "本次扣费结果待确认，请在用量账单中查看状态");
            }
            if (!chatInvocationRepository.transition(invocation, ChatInvocation.DEDUCTING, ChatInvocation.DEDUCTED)
                    || !chatInvocationRepository.transition(invocation, ChatInvocation.DEDUCTED, ChatInvocation.CALLING)) {
                throw pendingInvocation();
            }
        } else {
            balance = queryBalanceOrUnknown(token);
        }
        return balance;
    }

    /** 模型调用阶段：失败时按原扣费号退款并落 FAILED 记录。 */
    private String invokeModelForInvocation(ChatbotAskRequestDTO request, String token, ChatInvocation invocation,
                                            ChatbotRuntimeConfig config, boolean remote, int cost, String userId) {
        String requestId = invocation.getRequestId();
        try {
            return remote
                    ? callDeepSeek(request.getMessage(), config.apiKey, invocation.getBaseUrl(), invocation.getModel())
                    : localFallback(request.getMessage());
        } catch (Exception e) {
            String failureAnswer = cost > 0
                    ? handleRefundAfterAiFailure(token, requestId, userId) : "AI 服务暂时不可用，本次未消费积分";
            try {
                chatInvocationRepository.complete(invocation, ChatInvocation.CALLING, ChatInvocation.FAILED,
                        null, ResponseCode.UN_ERROR.getCode(), failureAnswer);
            } catch (Exception storageException) {
                // 退款仍由原会话／Job 接管，调用记录写入失败不能阻断资金补偿。
                log.error("Failed to record AI failure invocationId:{}", invocation.getInvocationId(), storageException);
            }
            throw new AppException(ResponseCode.UN_ERROR.getCode(), failureAnswer);
        }
    }

    private void importLegacyResult(ChatInvocation invocation, ChatRequestIdempotencySupport.CachedChatResponse cached) {
        ChatbotAskResponseDTO response = ChatbotAskResponseDTO.builder()
                .intent("chat").toolName(cached.getToolName()).success(cached.isSuccess()).answer(cached.getAnswer())
                .creditDeducted(cached.getCreditDeducted()).creditBalance(cached.getCreditBalance())
                .requestId(invocation.getRequestId()).invocationId(invocation.getInvocationId())
                .invocationState(cached.isSuccess() ? ChatInvocation.SUCCEEDED : ChatInvocation.FAILED).build();
        chatInvocationRepository.importLegacy(invocation, invocation.getState(), response.getInvocationState(),
                cached.getCreditDeducted(), JsonUtils.toJSONString(response), cached.getErrorCode(), cached.getErrorMessage());
    }

    private ChatbotAskResponseDTO replayInvocation(ChatInvocation invocation) {
        if (invocation != null && ChatInvocation.SUCCEEDED.equals(invocation.getState())) {
            if (StringUtils.isBlank(invocation.getResponseJson())) {
                throw new AppException(ResponseCode.UN_ERROR.getCode(), "结果已过保留期，请查看原账单");
            }
            return JsonUtils.parseObject(invocation.getResponseJson(), ChatbotAskResponseDTO.class);
        }
        if (invocation != null && invocation.isTerminal()) {
            throw new AppException(StringUtils.defaultIfBlank(invocation.getErrorCode(), ResponseCode.UN_ERROR.getCode()),
                    StringUtils.defaultIfBlank(invocation.getErrorMessage(), "请求未完成，请查看账单"));
        }
        throw pendingInvocation();
    }

    private void rejectInvocation(ChatInvocation invocation, String expectedState, String code, String message) {
        if (!chatInvocationRepository.complete(invocation, expectedState, ChatInvocation.REJECTED, null, code, message)) {
            throw pendingInvocation();
        }
        throw new AppException(code, message);
    }

    private BigDecimal queryBalanceOrUnknown(String token) {
        try {
            return marketCreditGatewayClient.fetchCreditBalance(token);
        } catch (Exception e) {
            log.warn("Credit balance unavailable for free invocation");
            return null;
        }
    }

    private static AppException pendingInvocation() {
        return new AppException(ResponseCode.UN_ERROR.getCode(), "原请求正在处理或结果待确认，请在用量账单中查看状态");
    }

    private static void validateRequestHash(ChatInvocation invocation, ChatbotAskRequestDTO request) {
        if (!requestHash(request).equals(invocation.getRequestHash())) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), "同一请求编号不能用于不同内容");
        }
    }

    private static String requestHash(ChatbotAskRequestDTO request) {
        return digest(JsonUtils.toJSONString(Arrays.asList(request.getMessage(), request.getActivityId())));
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private String resolveUserIdForAsk(String token, int effectiveCost, String authenticatedUser) {
        if (effectiveCost > 0) {
            if (StringUtils.isBlank(authenticatedUser)) {
                throw new AppException(ResponseCode.Login.TOKEN_ERROR.getCode(), ResponseCode.Login.TOKEN_ERROR.getInfo());
            }
            return authenticatedUser;
        }
        if (StringUtils.isNotBlank(token) && StringUtils.isBlank(authenticatedUser))
            throw new AppException(ResponseCode.Login.TOKEN_ERROR.getCode(), "登录已失效，请重新登录");
        return StringUtils.defaultIfBlank(authenticatedUser, "__anonymous__");
    }

    private ChatbotAskResponseDTO replayFromCache(ChatRequestIdempotencySupport.CachedChatResponse cached) {
        if (!cached.isSuccess() && StringUtils.isNotBlank(cached.getErrorCode())) {
            throw new AppException(cached.getErrorCode(),
                    StringUtils.defaultIfBlank(cached.getErrorMessage(), cached.getAnswer()));
        }
        return toResponseDto(cached);
    }

    private ChatbotAskResponseDTO toResponseDto(ChatRequestIdempotencySupport.CachedChatResponse cached) {
        return ChatbotAskResponseDTO.builder()
                .intent("chat")
                .toolName(cached.getToolName())
                .success(cached.isSuccess())
                .answer(cached.getAnswer())
                .creditDeducted(cached.getCreditDeducted())
                .creditBalance(cached.getCreditBalance())
                .build();
    }

    private String handleRefundAfterAiFailure(String token, String requestId, String acceptedUserId) {
        boolean refundSucceeded = false;
        // 已接受调用的补偿身份不随后续禁用／会话撤销消失；仅按原扣费号接续退款。
        String userId = acceptedUserId;
        try {
            marketCreditGatewayClient.refundCredit(token, requestId);
            if (StringUtils.isNotBlank(userId)) {
                chatCreditSessionSupport.markRefunded(userId, requestId);
            }
            refundSucceeded = true;
        } catch (Exception refundEx) {
            log.error("Refund failed after AI failure requestId:{}", requestId, refundEx);
            if (StringUtils.isNotBlank(userId)) {
                try {
                    marketCreditGatewayClient.markRefundPending(token, requestId);
                } catch (Exception pendingEx) {
                    chatCreditSessionSupport.markRefundPending(userId, requestId);
                }
            }
        }
        return resolveAiFailureUserMessage(refundSucceeded);
    }

    private String resolveAiFailureUserMessage(boolean refundSucceeded) {
        if (refundSucceeded) {
            return "AI 服务暂时不可用，已退还本次扣减的积分";
        }
        return "AI 服务暂时不可用。退款处理中，请稍后刷新余额查看是否已退还本次扣减的积分。";
    }

    /**
     * 按配置扣减本次对话积分：校验 Token、余额充足后扣款。
     * <p>effectiveCost 为 0 时跳过扣减，仅查询余额（未登录则返回 0）。</p>
     */
    private CreditDeductionResult applyCreditDeduction(String token, int effectiveCost, String requestId) {
        if (effectiveCost > 0 && StringUtils.isBlank(token)) {
            throw new AppException(ResponseCode.Login.TOKEN_ERROR.getCode(), ResponseCode.Login.TOKEN_ERROR.getInfo());
        }
        if (effectiveCost > 0) {
            BigDecimal balance = marketCreditGatewayClient.fetchCreditBalance(token);
            if (balance.compareTo(BigDecimal.valueOf(effectiveCost)) < 0) {
                throw new AppException(
                        ResponseCode.USER_CREDIT_ACCOUNT_NO_AVAILABLE_AMOUNT.getCode(),
                        "积分不足（需要 " + effectiveCost + " 积分，当前 " + balance + " 积分），请签到赚取积分或兑换后再试。");
            }
            BigDecimal newBalance = marketCreditGatewayClient.deductCredit(token, effectiveCost, requestId);
            return new CreditDeductionResult(requestId, BigDecimal.valueOf(effectiveCost), newBalance);
        }
        BigDecimal balance = StringUtils.isBlank(token)
                ? BigDecimal.ZERO
                : marketCreditGatewayClient.fetchCreditBalance(token);
        return new CreditDeductionResult(requestId, BigDecimal.ZERO, balance);
    }

    private ChatbotAskResponseDTO disabledResponse(String token) {
        BigDecimal balance = StringUtils.isBlank(token) ? BigDecimal.ZERO : marketCreditGatewayClient.fetchCreditBalance(token);
        return ChatbotAskResponseDTO.builder()
                .intent("chat")
                .toolName("disabled")
                .success(false)
                .answer("Chatbot 当前已在管理端关闭。")
                .creditDeducted(BigDecimal.ZERO)
                .creditBalance(balance)
                .build();
    }

    private int parseCostConfig(String val) {
        try {
            return Math.max(0, Integer.parseInt(val));
        } catch (NumberFormatException e) {
            return DEFAULT_COST_PER_ASK;
        }
    }

    private boolean isChargeableRemoteProvider(ChatbotRuntimeConfig runtimeConfig) {
        return runtimeConfig != null
                && PROVIDER_DEEPSEEK.equalsIgnoreCase(runtimeConfig.provider)
                && StringUtils.isNotBlank(runtimeConfig.apiKey);
    }

    private String callDeepSeek(String userMessage, String apiKey, String baseUrl, String model) {
        return aiProviderAdapter.generate(new AiProviderAdapter.Request(baseUrl, apiKey, model,
                List.of(new AiProviderAdapter.Message("user", userMessage)), 2048)).answer();
    }

    private String validateRemoteBaseUrl(String baseUrl) {
        return aiProviderAdapter.validateBaseUrl(baseUrl);
    }

    private String localFallback(String userMessage) {
        if (StringUtils.isBlank(userMessage)) {
            return "你好！我是 Lucky Draw AI 平台的智能助手。有什么我可以帮你的吗？";
        }
        if (StringUtils.containsIgnoreCase(userMessage, "你好") || StringUtils.containsIgnoreCase(userMessage, "hi")) {
            return "你好！我是 Lucky Draw AI 平台的智能助手。你可以通过页面上的按钮进行抽奖、签到、查询积分和兑换商品。有什么问题尽管问我！";
        }
        if (StringUtils.containsIgnoreCase(userMessage, "功能") || StringUtils.containsIgnoreCase(userMessage, "能做什么")) {
            return "本平台提供以下功能：\n1. 轮盘抽奖 - 点击 GO 按钮参与\n2. 每日签到 - 获取积分奖励\n3. 积分兑换 - 兑换抽奖次数\n4. 活动查询 - 查看当前活动信息\n如需使用这些功能，请使用页面上的按钮操作。";
        }
        return "感谢你的提问。对于抽奖、签到、查询积分和兑换商品等操作，请使用页面上的按钮完成。如果你对平台有其他疑问，请随时问我！";
    }

    private static final class CreditDeductionResult {
        private final String requestId;
        private final BigDecimal deducted;
        private final BigDecimal balance;

        private CreditDeductionResult(String requestId, BigDecimal deducted, BigDecimal balance) {
            this.requestId = requestId;
            this.deducted = deducted;
            this.balance = balance;
        }
    }

    /** 每请求一份不可变配置视图；Nacos 刷新不会在一次调用中混用不同代的提供商字段。 */
    private static final class ChatbotRuntimeConfig {
        private final boolean enabled;
        private final String provider;
        private final String apiKey;
        private final String baseUrl;
        private final String model;
        private final String costPerAsk;

        private ChatbotRuntimeConfig(boolean enabled, String provider, String apiKey,
                                     String baseUrl, String model, String costPerAsk) {
            this.enabled = enabled;
            this.provider = provider;
            this.apiKey = apiKey;
            this.baseUrl = baseUrl;
            this.model = model;
            this.costPerAsk = costPerAsk;
        }

        private static ChatbotRuntimeConfig from(Map<String, String> values) {
            if (values == null) {
                values = Collections.emptyMap();
            }
            return new ChatbotRuntimeConfig(
                    "true".equalsIgnoreCase(values.getOrDefault("enabled", "true")),
                    values.getOrDefault("provider", DEFAULT_PROVIDER),
                    values.getOrDefault("apiKey", DEFAULT_API_KEY),
                    values.getOrDefault("baseUrl", DEFAULT_BASE_URL),
                    values.getOrDefault("model", DEFAULT_MODEL),
                    values.getOrDefault("costPerAsk", String.valueOf(DEFAULT_COST_PER_ASK)));
        }
    }
}
