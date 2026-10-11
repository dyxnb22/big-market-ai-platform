package com.dyx.market.market.reward;

import com.dyx.market.domain.reward.model.TaskProgressEvent;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.trigger.api.dto.TaskProgressEventDTO;
import com.dyx.market.types.exception.AppException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

public class TaskProgressRepositoryTest {
    static final long TIME = 1780000000000L;
    private TaskProgressTestDatabase db;
    private TaskProgressRepository repository;

    @BeforeEach public void setUp() throws Exception {
        db = new TaskProgressTestDatabase();
        repository = new TaskProgressRepository(db.source,db.router,db.transactions);
    }
    @AfterEach public void clearRoute() { DBContextHolder.clear(); }
    static TaskProgressEvent event(String user,String id,String order) {
        return TaskProgressEvent.builder().userId(user).eventId(id).orderId(order)
                .eventType(TaskProgressEvent.RAFFLE_DRAW_COMPLETED).activityId(100401L)
                .occurredAt(TIME).resultVersion(1).build();
    }
    private void count(String user,String table,int expected) {
        assertEquals(Integer.valueOf(expected),db.shard(user).queryForObject("SELECT COUNT(*) FROM " + table,Integer.class));
    }

    @Test public void redeliveryAndRepairedIdsDoNotCountTheSameDrawTwice() {
        db.fact("user1","000000000001",100401,TIME,"used");
        assertEquals("APPLIED",repository.accept(event("user1","11111111111","000000000001")));
        assertEquals("DUPLICATE",repository.accept(event("user1","11111111111","000000000001")));
        assertEquals("DUPLICATE",repository.accept(event("user1","22222222222","000000000001")));
        count("user1","user_task_event",1); count("user1","user_reward_task_progress",1);
        db.fact("user1","000000000002",100401,TIME,"used");
        assertEquals("APPLIED",repository.accept(event("user1","33333333333","000000000002")));
        assertEquals(1,repository.firstDraw("user1").count());
        assertEquals("000000000001",repository.firstDraw("user1").sourceOrderId());
        count("user1","user_task_event",2); count("user1","task",0);
    }

    @Test public void anExistingEventIdCannotBeAssignedToAnotherValidOrder() {
        db.fact("user1","000000000001",100401,TIME,"used");
        db.fact("user1","000000000002",100401,TIME,"used");
        repository.accept(event("user1","11111111111","000000000001"));
        assertThrows(AppException.class,()->repository.accept(event("user1","11111111111","000000000002")));
        count("user1","user_task_event",1);
        assertEquals("000000000001",repository.firstDraw("user1").sourceOrderId());
    }

    @Test public void unknownForeignUnusedAndAlteredFactsCannotEstablishQualification() {
        db.fact("user1","000000000001",100401,TIME,"create");
        assertNull(repository.firstDraw("user1"));
        assertThrows(AppException.class,()->repository.accept(event("user1","11111111111","000000000001")));
        assertThrows(AppException.class,()->repository.accept(event("user2","11111111111","000000000001")));
        db.shard("user1").update("UPDATE user_raffle_order_003 SET order_state='used'");
        var changed=event("user1","11111111111","000000000001"); changed.setActivityId(100402L);
        assertThrows(AppException.class,()->repository.accept(changed));
        changed.setActivityId(100401L); changed.setOccurredAt(TIME+1000);
        assertThrows(AppException.class,()->repository.accept(changed));
        changed.setOccurredAt(TIME); changed.setResultVersion(2);
        assertThrows(AppException.class,()->repository.accept(changed));
        db.shard("user1").update("UPDATE user_raffle_order_003 SET strategy_id=10008");
        assertThrows(AppException.class,()->repository.accept(event("user1","22222222222","000000000001")));
        count("user1","user_task_event",0); count("user1","user_reward_task_progress",0);
    }

    @Test public void receiptAndProgressRollBackTogetherAndOriginalEventCanRetry() {
        db.fact("user1","000000000001",100401,TIME,"used");
        db.shard("user1").execute("ALTER TABLE user_reward_task_progress ADD CONSTRAINT reject_progress CHECK(progress_count=0)");
        assertThrows(DataIntegrityViolationException.class,()->repository.accept(event("user1","11111111111","000000000001")));
        count("user1","user_task_event",0); count("user1","user_reward_task_progress",0);
        db.shard("user1").execute("ALTER TABLE user_reward_task_progress DROP CONSTRAINT reject_progress");
        assertEquals("APPLIED",repository.accept(event("user1","11111111111","000000000001")));
    }

    @Test public void historicalQueryAndDelayedDeliveryShareTheSameSourceAndOriginalTime() {
        db.fact("user2","000000000001",100401,TIME,"used");
        DBContextHolder.setDBKey("db00"); DBContextHolder.setTBKey("outer");
        var progress=repository.firstDraw("user2");
        assertEquals("db00",DBContextHolder.getDBKey()); assertEquals("outer",DBContextHolder.getTBKey());
        assertEquals(TIME,progress.achievedAt()); assertEquals(1,progress.target());
        assertEquals("DUPLICATE",repository.accept(event("user2","11111111111","000000000001")));
        assertEquals("db00",DBContextHolder.getDBKey()); assertEquals("outer",DBContextHolder.getTBKey());
        count("user2","user_task_event",1); count("user2","user_reward_task_progress",1);
        count("user1","user_task_event",0);
    }

    @Test public void concurrentCopiesWithDifferentEnvelopeIdsShareOneReceiptAndQualification() throws Exception {
        db.fact("user1","000000000001",100401,TIME,"used");
        var pool=Executors.newFixedThreadPool(2); var ready=new CountDownLatch(2); var start=new CountDownLatch(1);
        try {
            var one=pool.submit(()->{ ready.countDown(); assertTrue(start.await(5,TimeUnit.SECONDS));
                return repository.accept(event("user1","11111111111","000000000001")); });
            var two=pool.submit(()->{ ready.countDown(); assertTrue(start.await(5,TimeUnit.SECONDS));
                return repository.accept(event("user1","22222222222","000000000001")); });
            assertTrue(ready.await(5,TimeUnit.SECONDS)); start.countDown();
            assertEquals(Set.of("APPLIED","DUPLICATE"),Set.of(one.get(10,TimeUnit.SECONDS),two.get(10,TimeUnit.SECONDS)));
            count("user1","user_task_event",1); count("user1","user_reward_task_progress",1);
        } finally { pool.shutdownNow(); }
    }

    @Test public void disabledStorageRejectsDeliveryInsteadOfAcknowledgingAnUnpersistedEvent() {
        var service=new TaskProgressApplicationService(repository);
        var input=TaskProgressEventDTO.builder().userId("user1").eventId("11111111111").orderId("000000000001")
                .eventType(TaskProgressEvent.RAFFLE_DRAW_COMPLETED).activityId(100401L).occurredAt(TIME).resultVersion(1).build();
        assertThrows(IllegalStateException.class,()->service.accept(input));
        db.fact("user1","000000000001",100401,TIME,"used");
        ReflectionTestUtils.setField(service,"storageEnabled",true);
        assertEquals("APPLIED",service.accept(input).getState());
        assertEquals("DUPLICATE",service.accept(input).getState());
    }
}
