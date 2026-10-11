package com.dyx.market.account.application;

import com.dyx.market.domain.credit.adapter.port.ICreditGrantOperationPort;
import com.dyx.market.domain.credit.model.entity.CreditGrantOperation;
import com.dyx.market.domain.credit.model.entity.TradeEntity;
import com.dyx.market.domain.credit.model.valobj.TradeNameVO;
import com.dyx.market.domain.credit.model.valobj.TradeTypeVO;
import com.dyx.market.domain.credit.service.ICreditAdjustService;
import com.dyx.market.trigger.api.dto.CreditRewardGrantRequestDTO;
import com.dyx.market.trigger.api.support.RewardGrantCommands;
import com.dyx.market.types.exception.AppException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class AccountPoolRewardGrantTest {
    private final ICreditGrantOperationPort operations = mock(ICreditGrantOperationPort.class);
    private final ICreditAdjustService credit = mock(ICreditAdjustService.class);
    private final AccountRewardGrantApplicationService service = new AccountRewardGrantApplicationService(
            operations, credit, mock(AccountCreditApplicationService.class), null, null);

    private static CreditRewardGrantRequestDTO request() {
        return CreditRewardGrantRequestDTO.builder().userId("pool-user").operationId("pool-claim:1")
                .outBusinessNo("original-draw-order").tradeName("AWARD").amount(new BigDecimal("7")).build();
    }
    private static CreditGrantOperation receipt(CreditRewardGrantRequestDTO request) {
        return CreditGrantOperation.builder().userId(request.getUserId()).operationId(request.getOperationId())
                .outBusinessNo(request.getOutBusinessNo()).amount(request.getAmount())
                .inputHash(RewardGrantCommands.fingerprint(request)).state("SUCCESS").orderId("credit-order").build();
    }
    @Test public void poolAwardUsesExistingAwardLedgerNameAndOriginalOperation() {
        var request = request();
        when(operations.find("pool-user", "pool-claim:1")).thenReturn(null, receipt(request));
        assertEquals("SUCCESS", service.grant(request).getState());
        var saved = ArgumentCaptor.forClass(TradeEntity.class);
        verify(credit).createOrder(saved.capture());
        var trade = saved.getValue();
        assertEquals(TradeNameVO.AWARD_CREDIT, trade.getTradeName());
        assertEquals(TradeTypeVO.FORWARD, trade.getTradeType());
        assertEquals(request.getAmount(), trade.getAmount());
        assertEquals(request.getOutBusinessNo(), trade.getOutBusinessNo());
        assertEquals(request.getOperationId(), trade.getGrantCommand().getOperationId());
        assertEquals(RewardGrantCommands.fingerprint(request), trade.getGrantCommand().getInputHash());
    }
    @Test public void confirmedPoolAwardReplayDoesNotCreateAnotherCreditOrder() {
        var request = request();
        when(operations.find("pool-user", "pool-claim:1")).thenReturn(receipt(request));
        assertEquals("credit-order", service.grant(request).getOrderId());
        assertEquals("credit-order", service.grant(request).getOrderId());
        verifyNoInteractions(credit);
        request.setAmount(new BigDecimal("8"));
        assertThrows(AppException.class, () -> service.grant(request));
        verifyNoInteractions(credit);
    }
}
