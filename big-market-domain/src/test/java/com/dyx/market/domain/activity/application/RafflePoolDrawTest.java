package com.dyx.market.domain.activity.application;

import com.dyx.market.domain.activity.adapter.port.*;
import com.dyx.market.domain.activity.model.entity.UserRaffleOrderEntity;
import com.dyx.market.domain.activity.service.IRaffleActivityPartakeService;
import com.dyx.market.domain.award.model.entity.UserAwardRecordEntity;
import com.dyx.market.domain.strategy.adapter.port.IStrategyStockConfirmCompensationPort;
import com.dyx.market.domain.strategy.model.entity.RaffleAwardEntity;
import com.dyx.market.domain.strategy.model.valobj.StrategyAwardStockKeyVO;
import com.dyx.market.domain.strategy.repository.IStrategyRepository;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.Date;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

public class RafflePoolDrawTest {
    private RaffleApplicationService application;
    private IActivityPrizePoolPort pools;
    private IRaffleActivityPartakeService partake;
    private IStrategyDecisionPort decisions;
    private IAwardFulfillmentPort awards;
    private IStrategyRepository stocks;
    private IActivityAccountPort accounts;
    private UserRaffleOrderEntity order;
    private ActivityDrawRequestEntity request;
    private RaffleAwardEntity prize;
    @BeforeEach public void setup() throws Exception {
        application = new RaffleApplicationService(); pools = mock(IActivityPrizePoolPort.class);
        partake = mock(IRaffleActivityPartakeService.class); decisions = mock(IStrategyDecisionPort.class);
        awards = mock(IAwardFulfillmentPort.class); stocks = mock(IStrategyRepository.class); accounts = mock(IActivityAccountPort.class);
        inject("pools", pools); inject("raffleActivityPartakeService", partake); inject("strategyDecisionPort", decisions);
        inject("awardFulfillmentPort", awards); inject("strategyRepository", stocks); inject("activityAccountPort", accounts);
        inject("strategyStockConfirmCompensationPort", mock(IStrategyStockConfirmCompensationPort.class));
        order = UserRaffleOrderEntity.builder().userId("u").activityId(900000001L).strategyId(900000001L)
                .orderId("order0000001").orderTime(new Date()).endDateTime(new Date()).build();
        request = ActivityDrawRequestEntity.builder().userId("u").activityId(900000001L).requestId("fixed-request").build();
        prize = RaffleAwardEntity.builder().awardId(900000001).awardTitle("prize").sort(1).awardConfig("17,17").stockReserved(true)
                .stockReservation(StrategyAwardStockKeyVO.builder().strategyId(900000001L).awardId(900000001).reservationId(order.getOrderId()).lockSurplus(1L).build()).build();
        when(pools.manages(900000001L)).thenReturn(true); when(pools.lock(request)).thenReturn(() -> {});
        when(pools.begin(request)).thenReturn(order); when(pools.freezePrize(eq(order), any())).thenReturn(prize);
    }
    @Test public void duplicatesReplayAcceptedPrizeWithoutAnotherQuotaOrStrategyCall() {
        when(pools.recordedPrize(order)).thenReturn(prize); when(pools.awardPersisted(order)).thenReturn(true);
        assertEquals(new java.math.BigDecimal("17"), application.executeDraw(request).getRewardCredit());
        assertEquals(order.getOrderId(), application.executeDraw(request).getOrderId());
        verify(partake, never()).createAcceptedOrder(any()); verify(decisions, never()).performRaffle(any());
        verify(awards, never()).saveUserAwardRecord(any()); verify(stocks, never()).releaseAwardStockReservation(any());
    }
    @Test public void lostAwardCommitReplyIsVerifiedBeforeAnyCompensation() {
        when(pools.recordedPrize(order)).thenReturn(prize); when(pools.awardPersisted(order)).thenReturn(false, true);
        doThrow(new IllegalStateException("lost commit reply")).when(awards).saveUserAwardRecord(any(UserAwardRecordEntity.class));
        assertEquals(order.getOrderId(), application.executeDraw(request).getOrderId());
        verify(pools).complete(order); verify(stocks).confirmAwardStockReservation(prize.getStockReservation());
        verify(stocks, never()).releaseAwardStockReservation(any()); verify(accounts, never()).compensatePartakeOrder(any(), any(), any(), any());
    }
    @Test public void unknownAwardWriteRetainsTheOriginalReservation() {
        when(pools.recordedPrize(order)).thenReturn(prize); when(pools.awardPersisted(order)).thenReturn(false);
        doThrow(new IllegalStateException("lost reply")).when(awards).saveUserAwardRecord(any());
        assertThrows(IllegalStateException.class, () -> application.executeDraw(request));
        verify(pools, never()).fail(any(), any()); verify(stocks, never()).releaseAwardStockReservation(any());
        verify(accounts, never()).compensatePartakeOrder(any(), any(), any(), any());
    }
    @Test public void quotaTimeoutDoesNotStartAnotherDraw() {
        when(pools.startPartake(order)).thenReturn(true);
        doThrow(new AppException(ResponseCode.UN_ERROR.getCode(), "quota unknown")).when(partake).createAcceptedOrder(order);
        assertThrows(AppException.class, () -> application.executeDraw(request));
        verify(pools).creationFailed(eq(order), any()); verify(decisions, never()).performRaffle(any());
        verify(pools, never()).fail(any(), any());
    }
    @Test public void finiteFallbackExhaustionUsesTheFencedFailurePath() {
        when(decisions.performRaffle(any())).thenThrow(new AppException(ResponseCode.POOL_STOCK_EXHAUSTED.getCode(), "exhausted"));
        assertThrows(AppException.class, () -> application.executeDraw(request));
        verify(pools).fail(order, null); verify(awards, never()).saveUserAwardRecord(any());
        verify(accounts, never()).compensatePartakeOrder(any(), any(), any(), any());
    }
    private void inject(String name, Object value) throws Exception {
        var field = RaffleApplicationService.class.getDeclaredField(name); field.setAccessible(true); field.set(application, value);
    }
}
