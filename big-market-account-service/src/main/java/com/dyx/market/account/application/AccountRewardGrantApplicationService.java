package com.dyx.market.account.application;

import com.dyx.market.domain.credit.adapter.port.ICreditGrantOperationPort;
import com.dyx.market.domain.credit.model.entity.CreditGrantCommand;
import com.dyx.market.domain.credit.model.entity.CreditGrantOperation;
import com.dyx.market.domain.credit.model.entity.TradeEntity;
import com.dyx.market.domain.credit.model.valobj.TradeNameVO;
import com.dyx.market.domain.credit.model.valobj.TradeTypeVO;
import com.dyx.market.domain.credit.service.ICreditAdjustService;
import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.trigger.api.dto.CreditRewardGrantReceiptResponseDTO;
import com.dyx.market.trigger.api.dto.CreditRewardGrantRequestDTO;
import com.dyx.market.trigger.api.dto.CreditTradeReceiptResponseDTO;
import com.dyx.market.trigger.api.support.RewardGrantCommands;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import org.apache.commons.lang3.StringUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;

/** 新奖励的操作凭据封闭迟到写入；余额／流水／Outbox 仍由现有 credit 事务持有。 */
@Service
public class AccountRewardGrantApplicationService {
    private final ICreditGrantOperationPort operationPort;
    private final ICreditAdjustService creditAdjustService;
    private final AccountCreditApplicationService creditQueries;
    private final IDBRouterStrategy router;
    private final TransactionTemplate transactions;

    public AccountRewardGrantApplicationService(ICreditGrantOperationPort operationPort,
            ICreditAdjustService creditAdjustService, AccountCreditApplicationService creditQueries,
            IDBRouterStrategy router, TransactionTemplate transactions) {
        this.operationPort = operationPort;
        this.creditAdjustService = creditAdjustService;
        this.creditQueries = creditQueries;
        this.router = router;
        this.transactions = transactions;
    }

    public CreditRewardGrantReceiptResponseDTO grant(CreditRewardGrantRequestDTO request) {
        CreditGrantCommand command = command(request);
        CreditGrantOperation existing = operationPort.find(request.getUserId(), request.getOperationId());
        if (existing != null) {
            return checked(existing, command);
        }
        try {
            creditAdjustService.createOrder(TradeEntity.builder()
                    .userId(request.getUserId()).tradeName(tradeName(request))
                    .tradeType(TradeTypeVO.FORWARD).amount(request.getAmount())
                    .outBusinessNo(request.getOutBusinessNo()).grantCommand(command).build());
        } catch (AppException e) {
            existing = operationPort.find(request.getUserId(), request.getOperationId());
            if (existing != null) {
                return checked(existing, command);
            }
            if (!ResponseCode.INDEX_DUP.getCode().equals(e.getCode())) {
                throw e;
            }
            // 另一操作／旧合同已经按同成功来源入账时，核对事实，不能将任何 DUP 视为成功。
            CreditTradeReceiptResponseDTO trade = creditQueries.queryCreditTradeReceipt(
                    request.getUserId(), request.getOutBusinessNo());
            if (!"SUCCESS".equals(trade.getState())) {
                throw new AppException(ResponseCode.UN_ERROR.getCode(), "奖励操作结果尚未确认，请按原操作编号查询");
            }
            boolean matches = request.getUserId().equals(trade.getUserId())
                    && "forward".equals(trade.getTradeType())
                    && tradeName(request).getName().equals(trade.getTradeName())
                    && request.getAmount().compareTo(trade.getTradeAmount()) == 0;
            return recordResolved(request, command, matches ? trade.getOrderId() : null,
                    matches ? null : "同一奖励来源已存在不同的交易内容");
        }
        existing = operationPort.find(request.getUserId(), request.getOperationId());
        if (existing == null) {
            throw new AppException(ResponseCode.UN_ERROR.getCode(), "奖励操作结果尚未确认，请按原操作编号查询");
        }
        return checked(existing, command);
    }

    public CreditRewardGrantReceiptResponseDTO query(String userId, String operationId) {
        if (StringUtils.isBlank(userId) || userId.length() > 128
                || StringUtils.isBlank(operationId) || operationId.length() > 64) {
            throw invalid("奖励操作查询参数非法");
        }
        CreditGrantOperation operation = operationPort.find(userId, operationId);
        return operation == null
                ? CreditRewardGrantReceiptResponseDTO.builder().userId(userId).operationId(operationId).state("NOT_FOUND").build()
                : receipt(operation);
    }

    public CreditRewardGrantReceiptResponseDTO cancel(CreditRewardGrantRequestDTO originalRequest) {
        CreditGrantCommand command = command(originalRequest);
        return recordResolved(originalRequest, command, null, "原奖励操作已取消，不再接受迟到授予");
    }

    private CreditRewardGrantReceiptResponseDTO recordResolved(CreditRewardGrantRequestDTO request,
            CreditGrantCommand command, String knownOrderId, String rejection) {
        try {
            DBRouterTemplate.executeOnShard(router, request.getUserId(), () -> transactions.execute(status -> {
                operationPort.begin(request.getUserId(), command, request.getOutBusinessNo(), request.getAmount());
                if (knownOrderId != null) {
                    operationPort.succeed(request.getUserId(), command, knownOrderId);
                } else {
                    operationPort.reject(request.getUserId(), command, ResponseCode.ILLEGAL_PARAMETER.getCode(), rejection);
                }
                return null;
            }));
        } catch (DuplicateKeyException e) {
            // 与正在提交的授予／取消争同一唯一键；等该事务终结后读其真实结果。
        }
        CreditGrantOperation operation = operationPort.find(request.getUserId(), request.getOperationId());
        if (operation == null) {
            throw new AppException(ResponseCode.UN_ERROR.getCode(), "奖励操作结果尚未确认，请按原操作编号查询");
        }
        return checked(operation, command);
    }

    private static CreditRewardGrantReceiptResponseDTO checked(CreditGrantOperation operation, CreditGrantCommand command) {
        if (!command.getInputHash().equals(operation.getInputHash())) {
            throw invalid("同一奖励操作编号不能用于不同内容");
        }
        return receipt(operation);
    }

    private static CreditRewardGrantReceiptResponseDTO receipt(CreditGrantOperation operation) {
        return CreditRewardGrantReceiptResponseDTO.builder()
                .userId(operation.getUserId()).operationId(operation.getOperationId()).inputHash(operation.getInputHash())
                .outBusinessNo(operation.getOutBusinessNo()).amount(operation.getAmount()).state(operation.getState())
                .orderId(operation.getOrderId()).errorCode(operation.getErrorCode()).errorMessage(operation.getErrorMessage()).build();
    }

    private static CreditGrantCommand command(CreditRewardGrantRequestDTO request) {
        if (request == null || StringUtils.isBlank(request.getUserId()) || request.getUserId().length() > 128
                || StringUtils.isBlank(request.getOperationId()) || request.getOperationId().length() > 64
                || !request.getOperationId().matches("[A-Za-z0-9:_-]+")
                || StringUtils.isBlank(request.getOutBusinessNo()) || request.getOutBusinessNo().length() > 64
                || !positiveAmount(request.getAmount())
                || (request.getEligibleHoldingBelow() != null && !positiveAmount(request.getEligibleHoldingBelow()))) {
            throw invalid("奖励操作参数非法或超过当前积分精度／长度范围");
        }
        tradeName(request);
        return CreditGrantCommand.builder().operationId(request.getOperationId())
                .inputHash(RewardGrantCommands.fingerprint(request))
                .eligibleHoldingBelow(request.getEligibleHoldingBelow()).build();
    }

    private static boolean positiveAmount(BigDecimal value) {
        return value != null && value.signum() > 0 && value.stripTrailingZeros().scale() <= 6
                && value.compareTo(new BigDecimal("99999999999999.999999")) <= 0;
    }

    private static TradeNameVO tradeName(CreditRewardGrantRequestDTO request) {
        String name = RewardGrantCommands.tradeName(request);
        if ("REBATE".equals(name)) return TradeNameVO.REBATE;
        if ("TASK_REWARD".equals(name)) return TradeNameVO.TASK_REWARD;
        if ("AWARD".equals(name)) return TradeNameVO.AWARD_CREDIT;
        throw invalid("奖励交易名称只能为 REBATE、TASK_REWARD 或 AWARD");
    }

    private static AppException invalid(String message) {
        return new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), message);
    }
}
