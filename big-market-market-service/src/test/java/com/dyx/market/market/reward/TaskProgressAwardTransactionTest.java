package com.dyx.market.market.reward;

import com.dyx.market.types.util.JsonUtils;
import com.dyx.market.domain.award.adapter.event.SendAwardMessageEvent;
import com.dyx.market.domain.award.adapter.port.IAwardActivityOrderPort;
import com.dyx.market.domain.award.model.aggregate.UserAwardRecordAggregate;
import com.dyx.market.domain.award.model.entity.TaskEntity;
import com.dyx.market.domain.award.model.entity.UserAwardRecordEntity;
import com.dyx.market.domain.award.model.valobj.AwardStateVO;
import com.dyx.market.domain.award.model.valobj.TaskStateVO;
import com.dyx.market.domain.reward.model.TaskProgressEvent;
import com.dyx.market.infrastructure.adapter.port.LocalAwardDispatchTaskOutboxPort;
import com.dyx.market.infrastructure.adapter.port.LocalTaskProgressOutboxPort;
import com.dyx.market.infrastructure.adapter.repository.AwardDispatchSupport;
import com.dyx.market.infrastructure.dao.ITaskDao;
import com.dyx.market.infrastructure.dao.IUserAwardRecordDao;
import com.dyx.market.infrastructure.event.EventPublisher;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.types.event.BaseEvent;
import com.dyx.market.types.exception.AppException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real local transactions using AwardDispatchSupport and the two actual Outbox adapters. */
public class TaskProgressAwardTransactionTest {
    private TaskProgressTestDatabase db;
    private AwardDispatchSupport awards;
    private LocalTaskProgressOutboxPort outbox;
    private ITaskDao tasks;
    private EventPublisher publisher;
    private UserAwardRecordAggregate aggregate;

    @BeforeEach public void setUp() throws Exception {
        db=new TaskProgressTestDatabase(); awards=new AwardDispatchSupport(); tasks=mock(ITaskDao.class);
        publisher=mock(EventPublisher.class);
        doAnswer(i->{ com.dyx.market.infrastructure.dao.po.Task task=i.getArgument(0);
            db.routed.update("INSERT INTO task (user_id,topic,message_id,message,state) VALUES (?,?,?,?,?)",
                    task.getUserId(),task.getTopic(),task.getMessageId(),task.getMessage(),task.getState()); return null;
        }).when(tasks).insert(any());
        doAnswer(i->{ com.dyx.market.infrastructure.dao.po.Task task=i.getArgument(0);
            db.routed.update("UPDATE task SET state='completed' WHERE user_id=? AND message_id=?",task.getUserId(),task.getMessageId()); return null;
        }).when(tasks).updateTaskSendMessageCompleted(any());
        var records=mock(IUserAwardRecordDao.class);
        doAnswer(i->{ com.dyx.market.infrastructure.dao.po.UserAwardRecord r=i.getArgument(0);
            db.routed.update("INSERT INTO user_award_record_" + DBContextHolder.getTBKey()
                    + " (user_id,activity_id,strategy_id,order_id,award_id,award_title,award_time,award_state) VALUES (?,?,?,?,?,?,?,?)",
                    r.getUserId(),r.getActivityId(),r.getStrategyId(),r.getOrderId(),r.getAwardId(),r.getAwardTitle(),r.getAwardTime(),r.getAwardState()); return null;
        }).when(records).insert(any());
        IAwardActivityOrderPort order=(user,id)->db.routed.update("UPDATE user_raffle_order_" + DBContextHolder.getTBKey()
                + " SET order_state='used' WHERE user_id=? AND order_id=? AND order_state='create'",user,id);
        var legacy=new LocalAwardDispatchTaskOutboxPort(); ReflectionTestUtils.setField(legacy,"taskDao",tasks);
        outbox=new LocalTaskProgressOutboxPort(tasks,db.source); ReflectionTestUtils.setField(outbox,"enabled",true);
        ReflectionTestUtils.setField(outbox,"storageEnabled",true);
        ReflectionTestUtils.setField(awards,"userAwardRecordDao",records);
        ReflectionTestUtils.setField(awards,"awardActivityOrderPort",order);
        ReflectionTestUtils.setField(awards,"awardDispatchTaskOutboxPort",legacy);
        ReflectionTestUtils.setField(awards,"taskProgressOutboxPort",outbox);
        ReflectionTestUtils.setField(awards,"dbRouter",db.router);
        ReflectionTestUtils.setField(awards,"transactionTemplate",db.transactions);
        ReflectionTestUtils.setField(awards,"eventPublisher",publisher);
        db.shard("user1").update("INSERT INTO user_raffle_order_003 (user_id,activity_id,activity_name,strategy_id,order_id,order_time,order_state)"
                + " VALUES ('user1',100401,'fixture',10007,'000000000001',CURRENT_TIMESTAMP,'create')");
        var award=UserAwardRecordEntity.builder().userId("user1").activityId(100401L).strategyId(10007L)
                .orderId("000000000001").awardId(101).awardTitle("fixture").awardState(AwardStateVO.create)
                .awardTime(new Date(TaskProgressRepositoryTest.TIME+789)).build();
        var send=BaseEvent.EventMessage.<SendAwardMessageEvent.SendAwardMessage>builder().id("99999999999")
                .timestamp(new Date()).data(new SendAwardMessageEvent.SendAwardMessage()).build();
        aggregate=UserAwardRecordAggregate.builder().userAwardRecordEntity(award)
                .taskEntity(TaskEntity.builder().userId("user1").topic("send_award").messageId(send.getId())
                        .message(send).state(TaskStateVO.create).build()).build();
    }
    @AfterEach public void clearRoute() { DBContextHolder.clear(); }
    private int count(String table) { return db.shard("user1").queryForObject("SELECT COUNT(*) FROM " + table,Integer.class); }

    @Test public void drawCommitIncludesBothOutboxesAndTheOriginalUsedOrder() {
        doAnswer(i->{
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals(2,count("task")); assertEquals(1,count("user_award_record_003"));
            return null;
        }).when(publisher).publish(eq("send_award"),any(BaseEvent.EventMessage.class));
        awards.saveUserAwardRecord(aggregate);
        assertEquals("used",db.shard("user1").queryForObject("SELECT order_state FROM user_raffle_order_003",String.class));
        String payload=db.shard("user1").queryForObject("SELECT message FROM task WHERE topic='task_progress'",String.class);
        var message=JsonUtils.parseTree(payload); var data=message.path("data");
        assertEquals(JsonUtils.text(message,"id"),JsonUtils.text(data,"eventId"));
        assertEquals(11,JsonUtils.text(message,"id").length()); assertTrue(payload.length()<=512);
        assertEquals("000000000001",JsonUtils.text(data,"orderId")); assertEquals("user1",JsonUtils.text(data,"userId"));
        long savedTime=db.shard("user1").queryForObject("SELECT award_time FROM user_award_record_003",
                java.sql.Timestamp.class).getTime();
        assertEquals(TaskProgressRepositoryTest.TIME+1000,savedTime);
        assertEquals(savedTime,JsonUtils.longOrZero(data,"occurredAt"));
        assertEquals(TaskProgressEvent.RAFFLE_DRAW_COMPLETED,JsonUtils.text(data,"eventType"));
        assertEquals("create",db.shard("user1").queryForObject("SELECT state FROM task WHERE topic='task_progress'",String.class));
        var progress=new TaskProgressRepository(db.source,db.router,db.transactions);
        var event=JsonUtils.mapper().convertValue(data, TaskProgressEvent.class);
        assertEquals("APPLIED",progress.accept(event));
        assertEquals("DUPLICATE",progress.accept(event));
        assertEquals(savedTime,progress.firstDraw("user1").achievedAt());
        assertThrows(AppException.class,()->awards.saveUserAwardRecord(aggregate));
        assertEquals(2,count("task"));
        verify(publisher,times(1)).publish(eq("send_award"),any(BaseEvent.EventMessage.class));
        verify(publisher,never()).publish(eq("task_progress"),any(BaseEvent.EventMessage.class));
    }

    @Test public void progressOutboxFailureRollsBackAwardOrderAndLegacyOutboxBeforeAnyPublish() {
        doThrow(new DataIntegrityViolationException("fixture outbox failure")).when(tasks)
                .insert(argThat(t->"task_progress".equals(t.getTopic())));
        assertThrows(DataIntegrityViolationException.class,()->awards.saveUserAwardRecord(aggregate));
        assertEquals(0,count("task")); assertEquals(0,count("user_award_record_003"));
        assertEquals("create",db.shard("user1").queryForObject("SELECT order_state FROM user_raffle_order_003",String.class));
        verifyNoInteractions(publisher);
    }

    @Test public void alreadyUsedOrderCannotCreateEitherOutboxOrAnAwardRecord() {
        db.shard("user1").update("UPDATE user_raffle_order_003 SET order_state='used'");
        assertThrows(AppException.class,()->awards.saveUserAwardRecord(aggregate));
        assertEquals(0,count("task")); assertEquals(0,count("user_award_record_003")); verifyNoInteractions(publisher);
    }

    @Test public void producerSwitchAndTransactionGuardKeepTheLegacyPathExplicit() {
        ReflectionTestUtils.setField(outbox,"enabled",false);
        awards.saveUserAwardRecord(aggregate); assertEquals(1,count("task"));
        ReflectionTestUtils.setField(outbox,"enabled",true);
        assertThrows(IllegalStateException.class,()->outbox.appendRaffleCompleted(aggregate.getUserAwardRecordEntity()));
        ReflectionTestUtils.setField(outbox,"storageEnabled",false);
        assertThrows(IllegalStateException.class,outbox::afterPropertiesSet);
    }
}
