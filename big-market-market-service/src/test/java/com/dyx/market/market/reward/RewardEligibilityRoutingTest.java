package com.dyx.market.market.reward;

import com.dyx.market.infrastructure.dao.IUserAwardRecordDao;
import com.dyx.market.infrastructure.dao.po.UserAwardRecord;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.middleware.db.router.config.DBRouterProperties;
import com.dyx.market.middleware.db.router.strategy.HashDBRouterStrategy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Eligibility must query the user's real shard; an unavailable fact is not a completed task. */
public class RewardEligibilityRoutingTest {
    private RewardApplicationService application;
    private IUserAwardRecordDao records;

    @BeforeEach public void setUp() {
        var properties = new DBRouterProperties();
        properties.setDbCount(2);
        properties.setTbCount(4);
        var repository = mock(RewardRepository.class);
        when(repository.rule()).thenReturn(new RewardRepository.Rule(1, "首次抽奖", "first_draw_v1", new BigDecimal("30")));
        records = mock(IUserAwardRecordDao.class);
        application = new RewardApplicationService(repository, records);
        ReflectionTestUtils.setField(application, "dbRouter", new HashDBRouterStrategy(properties));
        ReflectionTestUtils.setField(application, "storageEnabled", true);
        ReflectionTestUtils.setField(application, "admissionsEnabled", true);
        DBContextHolder.clear();
    }

    @AfterEach public void clearRouting() { DBContextHolder.clear(); }

    @Test public void usersOnDifferentDatabasesReadTheirOwnFactsAndRestoreTheCallerRoute() {
        when(records.queryUserAwardRecordListByUserId(any())).thenAnswer(invocation -> {
            UserAwardRecord query = invocation.getArgument(0);
            assertEquals("003", DBContextHolder.getTBKey());
            if ("user1".equals(query.getUserId())) {
                assertEquals("db01", DBContextHolder.getDBKey());
                return List.of(record("user1", "original0001"));
            }
            assertEquals("user2", query.getUserId());
            assertEquals("db02", DBContextHolder.getDBKey());
            return List.of();
        });
        DBContextHolder.setDBKey("db00");
        DBContextHolder.setTBKey("outer");
        assertTrue(application.firstDraw("user1").isEligible());
        assertFalse(application.firstDraw("user2").isEligible());
        assertEquals("db00", DBContextHolder.getDBKey());
        assertEquals("outer", DBContextHolder.getTBKey());
        verify(records, times(2)).queryUserAwardRecordListByUserId(any());
    }

    @Test public void aFactReadFailureIsPropagatedAndNeverConvertedToEligibility() {
        when(records.queryUserAwardRecordListByUserId(any())).thenThrow(new IllegalStateException("shard unavailable"));
        assertThrows(IllegalStateException.class, () -> application.claimFirstDraw("user1"));
        assertNull(DBContextHolder.getDBKey());
        assertNull(DBContextHolder.getTBKey());
    }

    @Test public void aForeignUserRecordCannotEstablishEligibility() {
        when(records.queryUserAwardRecordListByUserId(any())).thenReturn(List.of(record("other-user", "original0002")));
        assertFalse(application.firstDraw("user1").isEligible());
    }

    private static UserAwardRecord record(String userId, String orderId) {
        var record = new UserAwardRecord();
        record.setUserId(userId);
        record.setOrderId(orderId);
        return record;
    }
}
