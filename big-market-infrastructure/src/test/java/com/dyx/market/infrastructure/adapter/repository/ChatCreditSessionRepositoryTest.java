package com.dyx.market.infrastructure.adapter.repository;

import com.dyx.market.infrastructure.dao.IChatCreditSessionDao;
import com.dyx.market.infrastructure.dao.po.ChatCreditSession;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class ChatCreditSessionRepositoryTest {

    @Mock
    private IChatCreditSessionDao chatCreditSessionDao;

    @Mock
    private IDBRouterStrategy dbRouter;

    @InjectMocks
    private ChatCreditSessionRepository repository;

    @Test
    public void tryBeginRefund_acceptsPendingState() {
        when(chatCreditSessionDao.casRefundState("u1", "r1",
                ChatCreditSessionRepository.REFUND_NONE, ChatCreditSessionRepository.REFUND_REFUNDING)).thenReturn(0);
        when(chatCreditSessionDao.casRefundState("u1", "r1",
                ChatCreditSessionRepository.REFUND_PENDING, ChatCreditSessionRepository.REFUND_REFUNDING)).thenReturn(1);

        assertTrue(repository.tryBeginRefund("u1", "r1"));

        verify(dbRouter).doRouter("u1");
        verify(dbRouter).clear();
        verify(chatCreditSessionDao).casRefundState(eq("u1"), eq("r1"),
                eq(ChatCreditSessionRepository.REFUND_PENDING), eq(ChatCreditSessionRepository.REFUND_REFUNDING));
    }

    @Test
    public void recordDeduction_routesShardAndMarksDeductedOnDuplicate() {
        when(chatCreditSessionDao.insert(any(ChatCreditSession.class)))
                .thenThrow(new DuplicateKeyException("dup"));

        repository.recordDeduction("u1", "r1", 3);

        verify(dbRouter).doRouter("u1");
        verify(dbRouter).clear();
        verify(chatCreditSessionDao).markDeducted("u1", "r1");
        verify(chatCreditSessionDao, never()).updateRefundState(any());
    }

    @Test
    public void recordDeductingIntent_insertsDeductingState() {
        repository.recordDeductingIntent("u1", "r-intent", 4);

        verify(chatCreditSessionDao).insert(org.mockito.ArgumentMatchers.argThat(s ->
                Boolean.FALSE.equals(s.getDeducted())
                        && "deducting".equals(s.getDeductState())
                        && Integer.valueOf(4).equals(s.getDeductAmount())));
        verify(dbRouter).doRouter("u1");
        verify(dbRouter).clear();
    }

    @Test
    public void markRefundPending_doesNotDowngradeRefunded() {
        when(chatCreditSessionDao.queryByUserIdAndRequestId("u1", "r1"))
                .thenReturn(ChatCreditSession.builder()
                        .userId("u1")
                        .requestId("r1")
                        .refundState(ChatCreditSessionRepository.REFUND_REFUNDED)
                        .build());

        repository.markRefundPending("u1", "r1", 2);

        verify(dbRouter).doRouter("u1");
        verify(dbRouter).clear();
        verify(chatCreditSessionDao, never()).casRefundState(any(), any(), any(), any());
        verify(chatCreditSessionDao, never()).updateRefundState(any());
    }

    @Test
    public void findSession_routesShard() {
        when(chatCreditSessionDao.queryByUserIdAndRequestId("u1", "r1"))
                .thenReturn(ChatCreditSession.builder()
                        .userId("u1")
                        .requestId("r1")
                        .deductAmount(1)
                        .deducted(true)
                        .refundState(ChatCreditSessionRepository.REFUND_NONE)
                        .build());

        assertNotNull(repository.findSession("u1", "r1"));

        verify(dbRouter).doRouter("u1");
        verify(dbRouter).clear();
    }

    @Test
    public void findSession_blankUserIdReturnsNull() {
        assertNull(repository.findSession("", "r1"));
        verify(dbRouter, never()).doRouter(any());
    }
}
