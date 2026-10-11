package com.dyx.market.market.reward;

import com.dyx.market.infrastructure.dao.IUserAwardRecordDao;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.trigger.api.IAccountRewardGrantService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real task projection with mocked reward/account ports: progress never grants money. */
public class TaskProgressClaimBoundaryTest {
    private TaskProgressTestDatabase db;
    private TaskProgressRepository progress;
    private RewardRepository rewards;
    private RewardApplicationService application;
    private IUserAwardRecordDao legacyFacts;
    private IAccountRewardGrantService account;
    private RewardRepository.Rule rule;

    @BeforeEach public void setUp() throws Exception {
        db = new TaskProgressTestDatabase();
        progress = new TaskProgressRepository(db.source,db.router,db.transactions);
        var tasks = new TaskProgressApplicationService(progress);
        ReflectionTestUtils.setField(tasks,"storageEnabled",true);
        rewards = mock(RewardRepository.class);
        legacyFacts = mock(IUserAwardRecordDao.class);
        account = mock(IAccountRewardGrantService.class);
        rule = new RewardRepository.Rule(1,"首次抽奖","first_draw_v1",new BigDecimal("30"));
        when(rewards.rule()).thenReturn(rule);
        application = new RewardApplicationService(rewards,legacyFacts);
        ReflectionTestUtils.setField(application,"taskProgress",tasks);
        ReflectionTestUtils.setField(application,"dbRouter",db.router);
        ReflectionTestUtils.setField(application,"account",account);
        ReflectionTestUtils.setField(application,"storageEnabled",true);
        ReflectionTestUtils.setField(application,"admissionsEnabled",true);
    }
    @AfterEach public void clearRoute() { DBContextHolder.clear(); }

    @Test public void eventAndReadOnlyStatusCannotCreateAClaimOrReserveBudgetUntilManualSubmission() {
        db.fact("user1","000000000001",100401,TaskProgressRepositoryTest.TIME,"used");
        progress.accept(TaskProgressRepositoryTest.event("user1","11111111111","000000000001"));
        var available = application.firstDraw("user1");
        assertEquals("available",available.getState());
        assertEquals(Integer.valueOf(1),available.getProgressCount());
        assertNull(available.getClaimId());
        verify(rewards,never()).createFirstDraw(anyString(),anyString(),any());
        verify(rewards,never()).reserve(any());
        verifyNoInteractions(account,legacyFacts);
        assertEquals(Integer.valueOf(0),db.shard("user1").queryForObject("SELECT COUNT(*) FROM task",Integer.class));

        var original = claim("prepared");
        when(rewards.findFirstDraw("user1")).thenReturn(null,original);
        when(rewards.createFirstDraw("user1","000000000001",rule)).thenReturn(original);
        when(rewards.title(original)).thenReturn(rule.title());
        var pending = application.claimFirstDraw("user1");
        assertEquals("prepared",pending.getState());
        assertEquals(original.getClaimId(),pending.getClaimId());
        assertEquals(Integer.valueOf(1),pending.getProgressCount());
        verify(rewards,times(1)).createFirstDraw("user1","000000000001",rule);
        verify(rewards,times(1)).reserve(original);
        verify(rewards).noteAwaitingBudget(original);
        verify(rewards,never()).stageDispatch(any());
        verifyNoInteractions(account,legacyFacts);
    }

    @Test public void laterDrawAndRewardRuleChangeCannotResetQualificationOrReplaceAnExistingPaidClaim() {
        db.fact("user1","000000000001",100401,TaskProgressRepositoryTest.TIME,"used");
        // Historical reads and new deliveries share the same lifetime qualification.
        assertEquals("000000000001",progress.firstDraw("user1").sourceOrderId());
        db.fact("user1","000000000002",100401,TaskProgressRepositoryTest.TIME+1000,"used");
        var later = TaskProgressRepositoryTest.event("user1","22222222222","000000000002");
        later.setOccurredAt(TaskProgressRepositoryTest.TIME+1000);
        progress.accept(later);
        when(rewards.rule()).thenReturn(new RewardRepository.Rule(2,"新版本奖励","new_budget",new BigDecimal("60")));
        var original = claim("delivered");
        when(rewards.findFirstDraw("user1")).thenReturn(original);
        when(rewards.title(original)).thenReturn("原首抽奖励");
        var status = application.claimFirstDraw("user1");
        assertEquals("delivered",status.getState());
        assertEquals(original.getClaimId(),status.getClaimId());
        assertEquals(original.getOperationId(),status.getOperationId());
        assertEquals(new BigDecimal("30"),status.getRewardCredit());
        assertEquals("000000000001",status.getSourceOrderId());
        assertEquals(1,progress.firstDraw("user1").count());
        verify(rewards,never()).createFirstDraw(anyString(),anyString(),any());
        verify(rewards,never()).reserve(any());
        verifyNoInteractions(account,legacyFacts);
    }

    private static RewardClaim claim(String state) {
        String id = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        return RewardClaim.builder().userId("user1").claimId(id).operationId(id+":1")
                .outBusinessNo("reward_"+id+"_1").taskId("first_draw").windowKey("lifetime")
                .ruleVersion(1).rewardCredit(new BigDecimal("30")).sourceReference("000000000001")
                .state(state).build();
    }
}
