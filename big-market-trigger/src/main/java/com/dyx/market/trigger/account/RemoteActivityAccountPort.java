package com.dyx.market.trigger.account;

import com.dyx.market.domain.activity.adapter.port.IActivityAccountPort;
import com.dyx.market.domain.activity.adapter.port.IPendingRemoteWritePort;
import com.dyx.market.domain.activity.adapter.repository.IActivityRepository;
import com.dyx.market.domain.activity.model.aggregate.CreatePartakeOrderAggregate;
import com.dyx.market.trigger.api.IAccountCreditService;
import com.dyx.market.trigger.api.IAccountQuotaService;
import com.dyx.market.trigger.api.dto.AccountQuotaDecrementRequestDTO;
import com.dyx.market.trigger.api.dto.AccountQuotaRollbackRequestDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import com.dyx.market.types.common.RemoteWriteOperations;
import lombok.extern.slf4j.Slf4j;
import org.apache.dubbo.config.annotation.DubboReference;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import jakarta.annotation.Resource;
import java.math.BigDecimal;

/**
 * Docker Profile 下统一使用 account-service 的活动账户 Port。
 * <p>Partake Saga（{@link #savePartakeOrder}）：</p>
 * <ol>
 *   <li>同步 RPC {@link #decrementQuota}（幂等键 = 抽奖单 {@code orderId}）</li>
 *   <li>本地 {@code savePartakeOrderOnly} 仅存订单</li>
 *   <li>步骤 2 失败 → {@link #rollbackQuota} 补偿</li>
 * </ol>
 * <p>RPC 超时/结果未知时写入 {@code pending_remote_write} 待对账（{@link #persistUnknownQuotaRollback}）。</p>
 */
@Slf4j
@Component
@Profile("docker")
public class RemoteActivityAccountPort implements IActivityAccountPort {

    @Resource
    private IActivityRepository activityRepository;
    @Resource
    private IPendingRemoteWritePort pendingRemoteWritePort;

    @DubboReference(version = "1.0", check = false, injvm = false)
    private IAccountQuotaService accountQuotaService;

    @DubboReference(version = "1.0", check = false, injvm = false)
    private IAccountCreditService accountCreditService;

    @Override
    public boolean decrementQuota(String userId, Long activityId, String outBusinessNo) {
        log.info("[RemoteActivityAccountPort] decrementQuota userId:{} activityId:{} outBusinessNo:{}",
                userId, activityId, outBusinessNo);
        try {
            Response<Boolean> response = accountQuotaService.decrementQuota(
                    AccountQuotaDecrementRequestDTO.builder()
                            .userId(userId)
                            .activityId(activityId)
                            .outBusinessNo(outBusinessNo)
                            .build());
            if (response != null && ResponseCode.SUCCESS.getCode().equals(response.getCode())) {
                return Boolean.TRUE.equals(response.getData());
            }
            if (response != null && isDefiniteQuotaRejection(response.getCode())) {
                log.warn("[RemoteActivityAccountPort] decrementQuota rejected code:{} userId:{} outBusinessNo:{}",
                        response.getCode(), userId, outBusinessNo);
                return false;
            }
            log.warn("[RemoteActivityAccountPort] decrementQuota non-success code:{} userId:{} outBusinessNo:{}",
                    response == null ? "null" : response.getCode(), userId, outBusinessNo);
            persistUnknownQuotaRollback(userId, activityId, outBusinessNo);
            throw new AppException(ResponseCode.UN_ERROR.getCode(),
                    "远程配额扣减结果未知，已记录待对账回滚任务: " + outBusinessNo);
        } catch (Exception e) {
            if (e instanceof AppException) {
                throw (AppException) e;
            }
            log.error("[RemoteActivityAccountPort] decrementQuota remote failed userId:{} outBusinessNo:{}",
                    userId, outBusinessNo, e);
            persistUnknownQuotaRollback(userId, activityId, outBusinessNo);
            throw new AppException(ResponseCode.UN_ERROR.getCode(),
                    "远程配额扣减结果未知，已记录待对账回滚任务: " + outBusinessNo);
        }
    }

    @Override
    public BigDecimal queryUserCreditAccountAmount(String userId) {
        try {
            Response<BigDecimal> response = accountCreditService.queryUserCreditAccount(userId);
            if (response != null && ResponseCode.SUCCESS.getCode().equals(response.getCode())
                    && response.getData() != null) {
                return response.getData();
            }
            throw new AppException(ResponseCode.UN_ERROR.getCode(), "远程积分余额查询失败，请稍后重试");
        } catch (AppException e) {
            throw e;
        } catch (Exception e) {
            log.error("[RemoteActivityAccountPort] queryUserCreditAccountAmount failed userId:{}", userId, e);
            throw new AppException(ResponseCode.UN_ERROR.getCode(),
                    "远程积分余额查询结果未知，请按业务号对账后重试");
        }
    }

    @Override
    public void rollbackQuota(String userId, Long activityId, String outBusinessNo) {
        log.info("[RemoteActivityAccountPort] rollbackQuota userId:{} activityId:{} outBusinessNo:{}",
                userId, activityId, outBusinessNo);
        try {
            Response<Boolean> response = accountQuotaService.rollbackQuota(
                    AccountQuotaRollbackRequestDTO.builder()
                            .userId(userId)
                            .activityId(activityId)
                            .outBusinessNo(outBusinessNo)
                            .build());
            if (response != null && ResponseCode.SUCCESS.getCode().equals(response.getCode())) {
                return;
            }
            log.warn("[RemoteActivityAccountPort] rollbackQuota non-success code:{} userId:{} outBusinessNo:{}",
                    response == null ? "null" : response.getCode(), userId, outBusinessNo);
        } catch (Exception e) {
            log.error("[RemoteActivityAccountPort] rollbackQuota remote failed userId:{} outBusinessNo:{}",
                    userId, outBusinessNo, e);
        }
        persistUnknownQuotaRollback(userId, activityId, outBusinessNo);
        throw new AppException(ResponseCode.UN_ERROR.getCode(), "远程配额回滚结果未知，已记录待对账任务");
    }

    private void persistUnknownQuotaRollback(String userId, Long activityId, String outBusinessNo) {
        AccountQuotaRollbackRequestDTO request = AccountQuotaRollbackRequestDTO.builder()
                .userId(userId)
                .activityId(activityId)
                .outBusinessNo(outBusinessNo)
                .build();
        if (!pendingRemoteWritePort.enqueue(outBusinessNo, RemoteWriteOperations.QUOTA_ROLLBACK, request, userId)) {
            throw new AppException(ResponseCode.UN_ERROR.getCode(), "远程配额回滚失败，补偿任务参数无效");
        }
    }

    private boolean isDefiniteQuotaRejection(String code) {
        return ResponseCode.ACCOUNT_QUOTA_ERROR.getCode().equals(code)
                || ResponseCode.ACCOUNT_MONTH_QUOTA_ERROR.getCode().equals(code)
                || ResponseCode.ACCOUNT_DAY_QUOTA_ERROR.getCode().equals(code)
                || ResponseCode.ILLEGAL_PARAMETER.getCode().equals(code);
    }

    /**
     * Partake 持久化：先远程扣额度，再本地存订单；订单写入失败触发 quota 回滚。
     */
    @Override
    public void savePartakeOrder(CreatePartakeOrderAggregate aggregate) {
        String userId = aggregate.getUserId();
        Long activityId = aggregate.getActivityId();
        String outBusinessNo = aggregate.getUserRaffleOrderEntity().getOrderId();
        if (!decrementQuota(userId, activityId, outBusinessNo)) {
            throw new AppException(ResponseCode.ACCOUNT_QUOTA_ERROR.getCode(), ResponseCode.ACCOUNT_QUOTA_ERROR.getInfo());
        }
        try {
            activityRepository.savePartakeOrderOnly(aggregate);
        } catch (Exception e) {
            log.error("[RemoteActivityAccountPort] savePartakeOrderOnly failed, compensating userId:{} activityId:{} outBusinessNo:{}",
                    userId, activityId, outBusinessNo, e);
            try {
                rollbackQuota(userId, activityId, outBusinessNo);
            } catch (Exception compensationEx) {
                e.addSuppressed(compensationEx);
            }
            throw e;
        }
    }

    @Override
    public void saveAcceptedPartakeOrder(CreatePartakeOrderAggregate aggregate) {
        String orderId = aggregate.getUserRaffleOrderEntity().getOrderId();
        if (!decrementQuota(aggregate.getUserId(), aggregate.getActivityId(), orderId))
            throw new AppException(ResponseCode.ACCOUNT_QUOTA_ERROR.getCode(), ResponseCode.ACCOUNT_QUOTA_ERROR.getInfo());
        // A lost local commit response can still leave a real order. The pool queries it before
        // continuing; it never returns quota or creates another order solely on an exception.
        activityRepository.savePartakeOrderOnly(aggregate);
    }

    /**
     * 抽奖失败补偿：仅当订单仍为 {@code create} 时标记 failed 并回滚远程额度；
     * 已 {@code used} 的订单跳过回滚，避免误退额度。
     */
    @Override
    public void compensatePartakeOrder(String userId, Long activityId, String orderId, java.util.Date orderTime) {
        if (activityRepository.markRaffleOrderFailed(userId, orderId)) {
            rollbackQuota(userId, activityId, orderId);
        } else {
            log.warn("[RemoteActivityAccountPort] order is no longer create, skip rollback userId:{} activityId:{} orderId:{}",
                    userId, activityId, orderId);
        }
    }
}
