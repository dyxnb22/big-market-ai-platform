package com.dyx.market.market.pool;

import com.dyx.market.domain.activity.adapter.port.IActivityAccountPort;
import com.dyx.market.domain.activity.adapter.repository.IActivityRepository;
import com.dyx.market.domain.activity.model.entity.UserRaffleOrderEntity;
import com.dyx.market.domain.strategy.repository.IStrategyRepository;
import com.dyx.market.market.reward.RewardRepository;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import java.util.Date;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

public class ActivityPoolDrawAdapterTest {
    private ActivityPoolDrawAdapter adapter;
    private ActivityPoolRepository repository;
    private IActivityAccountPort accounts;
    private IStrategyRepository stocks;
    private UserRaffleOrderEntity order;
    private ActivityPool.Ticket ticket;
    @BeforeEach public void setup() {
        repository = mock(ActivityPoolRepository.class); accounts = mock(IActivityAccountPort.class); stocks = mock(IStrategyRepository.class);
        adapter = new ActivityPoolDrawAdapter(repository, mock(RewardRepository.class), accounts, stocks, mock(RedissonClient.class), mock(IActivityRepository.class));
        order = UserRaffleOrderEntity.builder().userId("u").activityId(900000001L).orderId("order0000001").orderTime(new Date()).build();
        ticket = new ActivityPool.Ticket("u", "request", order.getOrderId(), "pool", "claim", 900000001L, 900000001L,
                new Date(), new Date(), "CREATING", null, null, null, null, null, null, 0);
        when(repository.byOrder("u", order.getOrderId())).thenReturn(ticket);
    }
    @Test public void anUnknownQuotaWriteCannotStartAnotherQuotaAttempt() {
        AppException error = assertThrows(AppException.class, () -> adapter.admit(order));
        assertEquals(ResponseCode.UN_ERROR.getCode(), error.getCode());
        verify(repository, never()).admitted(any()); verifyNoInteractions(accounts, stocks);
    }
    @Test public void rollbackIntentPreventsAdoptingAnOrderWhoseQuotaMayBeReturned() {
        when(repository.orderState("u", order.getOrderId())).thenReturn("create");
        when(repository.quotaRollbackRecorded(ticket)).thenReturn(true);
        assertThrows(AppException.class, () -> adapter.admit(order)); verify(repository, never()).admitted(any());
    }
    @Test public void anInconclusiveAwardReadCannotRestoreQuotaOrStock() {
        when(repository.awardPersisted(ticket)).thenThrow(new IllegalStateException("read unavailable"));
        assertThrows(IllegalStateException.class, () -> adapter.fail(order, null));
        verifyNoInteractions(accounts, stocks); verify(repository, never()).failed(any());
    }
    @Test public void rollbackTimeoutKeepsTheTicketInFlight() {
        when(repository.orderState("u", order.getOrderId())).thenReturn("failed");
        doThrow(new AppException(ResponseCode.UN_ERROR.getCode(), "rollback unknown")).when(accounts).rollbackQuota("u", 900000001L, order.getOrderId());
        assertThrows(AppException.class, () -> adapter.fail(order, null));
        verify(repository).failing(ticket); verify(repository, never()).failed(any()); verifyNoInteractions(stocks);
    }
    @Test public void aUsedOrderCannotReleaseItsPrize() {
        when(repository.orderState("u", order.getOrderId())).thenReturn("used");
        assertThrows(AppException.class, () -> adapter.fail(order, null));
        verify(repository, never()).failed(any()); verifyNoInteractions(stocks);
    }
}
