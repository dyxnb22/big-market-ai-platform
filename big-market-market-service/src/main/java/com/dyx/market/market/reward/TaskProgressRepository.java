package com.dyx.market.market.reward;

import com.dyx.market.domain.reward.model.TaskProgressEvent;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/** First typed matcher: first_draw@1 accepts historical used orders, once globally/lifetime. */
@Repository
public class TaskProgressRepository {
    public static final int FIRST_DRAW_RULE_VERSION = 1;
    private final JdbcTemplate jdbc;
    private final IDBRouterStrategy router;
    private final TransactionTemplate transactions;

    public record Progress(String sourceOrderId, int count, int target, long achievedAt) { }
    public Progress firstPaidModelUse(String userId) {
        validateUser(userId);
        return DBRouterTemplate.executeOnShard(router,userId,()->transactions.execute(tx->{
            List<Progress> existing=jdbc.query("SELECT source_order_id,progress_count,target_count,achieved_at FROM user_reward_task_progress WHERE user_id=? AND task_id='first_model_use' AND scope_key='global' AND window_key='lifetime' FOR UPDATE",
                (rs,n)->new Progress(rs.getString(1),rs.getInt(2),rs.getInt(3),rs.getLong(4)),userId);
            if(!existing.isEmpty())return existing.get(0);
            List<Progress> facts=jdbc.query(paidModelSql()+" ORDER BY i.settled_at,i.invocation_id LIMIT 1",(rs,n)->new Progress(rs.getString(1),1,1,rs.getLong(2)),userId);
            if(facts.isEmpty())return null;
            Progress fact=facts.get(0);
            jdbc.update("INSERT IGNORE INTO user_reward_task_progress (user_id,task_id,scope_key,window_key,rule_version,progress_count,target_count,state,source_event_id,source_order_id,achieved_at) VALUES (?,'first_model_use','global','lifetime',1,1,1,'ACHIEVED',?,?,?)",
                userId,"ai_"+fact.sourceOrderId(),fact.sourceOrderId(),fact.achievedAt());
            return fact;
        }));
    }
    public String paidModelEvent(com.dyx.market.trigger.api.dto.TaskProgressEventDTO event) {
        if(event==null||!"AI_CALL_SETTLED".equals(event.getEventType())||event.getResultVersion()!=1)throw invalid("模型达成事实版本非法");
        validateUser(event.getUserId());
        com.dyx.market.trigger.api.support.AssetCommands.identifier(event.getOrderId(),64);
        return DBRouterTemplate.executeOnShard(router,event.getUserId(),()->{
            List<Long> facts=jdbc.query(paidModelSql()+" AND i.invocation_id=?",(rs,n)->rs.getLong(2),event.getUserId(),event.getOrderId());
            if(facts.size()!=1||facts.get(0)!=event.getOccurredAt())throw invalid("模型事件与原付费结算事实不一致");
            firstPaidModelUse(event.getUserId());return "APPLIED";
        });
    }
    private static String paidModelSql(){return """
        SELECT i.invocation_id,i.settled_at FROM ai_invocation i JOIN asset_reservation a
          ON a.user_id=i.user_id AND a.operation_id=i.invocation_id
        WHERE i.user_id=? AND i.state='SETTLED' AND a.state='SETTLED' AND a.charged_credit>0
          AND i.settled_at>0 AND i.result_json IS NOT NULL AND i.measured_json IS NOT NULL
          AND JSON_UNQUOTE(JSON_EXTRACT(i.model_snapshot,'$.provider'))='deepseek'
        """;}
    private record Fact(String userId, String orderUserId, String orderId, long activityId, long occurredAt) { }
    private record Receipt(String eventId, String inputHash) { }

    public TaskProgressRepository(@Qualifier("mysqlDataSource") DataSource source,
                                  IDBRouterStrategy router, TransactionTemplate transactions) {
        this.jdbc = new JdbcTemplate(source); this.router = router; this.transactions = transactions;
    }

    public String accept(TaskProgressEvent event) {
        validate(event);
        return DBRouterTemplate.executeOnShard(router, event.getUserId(),
                () -> transactions.execute(status -> apply(event)));
    }

    /** Rebuild from owner facts when an old draw has no event, or MQ delivery is delayed. */
    public Progress firstDraw(String userId) {
        validateUser(userId);
        return DBRouterTemplate.executeOnShard(router, userId, () -> transactions.execute(status -> {
            Progress current = progress(userId);
            if (current != null) return current;
            List<Fact> facts = jdbc.query(factSql() + " ORDER BY a.award_time,a.order_id LIMIT 1",
                    (rs,n) -> new Fact(rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4),rs.getTimestamp(5).getTime()), userId);
            if (facts.isEmpty()) return null;
            Fact fact = facts.get(0);
            if (!userId.equals(fact.userId()) || !userId.equals(fact.orderUserId()))
                throw invalid("任务事实用户与规范身份不一致");
            TaskProgressEvent event = TaskProgressEvent.builder()
                    .eventId("history_" + hash(userId.length() + ":" + userId + fact.orderId()))
                    .eventType(TaskProgressEvent.RAFFLE_DRAW_COMPLETED).userId(userId)
                    .orderId(fact.orderId()).activityId(fact.activityId()).occurredAt(fact.occurredAt())
                    .resultVersion(TaskProgressEvent.RESULT_VERSION).build();
            apply(event);
            return progress(userId);
        }));
    }

    private String apply(TaskProgressEvent event) {
        List<Fact> facts = jdbc.query(factSql() + " AND a.order_id=?",
                (rs,n) -> new Fact(rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4),rs.getTimestamp(5).getTime()),
                event.getUserId(),event.getOrderId());
        if (facts.size() != 1 || !event.getUserId().equals(facts.get(0).userId())
                || !event.getUserId().equals(facts.get(0).orderUserId()) || !event.getOrderId().equals(facts.get(0).orderId())
                || facts.get(0).activityId() != event.getActivityId()
                || facts.get(0).occurredAt() != event.getOccurredAt())
            throw invalid("任务事件与原已用抽奖订单／中奖事实不一致");
        String fingerprint = fingerprint(event);
        String canonicalEventId = event.getEventId();
        boolean duplicate = false;
        try {
            jdbc.update("""
                INSERT INTO user_task_event (user_id,event_id,event_type,order_id,activity_id,occurred_at,result_version,input_hash)
                VALUES (?,?,?,?,?,?,?,?)
                """, event.getUserId(),event.getEventId(),event.getEventType(),event.getOrderId(),
                    event.getActivityId(),event.getOccurredAt(),event.getResultVersion(),fingerprint);
        } catch (DuplicateKeyException e) {
            // Locking read sees the winning transaction even under MySQL repeatable-read.
            List<Receipt> originals = jdbc.query("""
                SELECT event_id,input_hash FROM user_task_event WHERE user_id=?
                  AND (event_id=? OR (event_type=? AND order_id=?)) FOR UPDATE
                """, (rs,n) -> new Receipt(rs.getString(1),rs.getString(2)),
                    event.getUserId(),event.getEventId(),event.getEventType(),event.getOrderId());
            if (originals.size() != 1 || !fingerprint.equals(originals.get(0).inputHash()))
                throw invalid("相同事件编号或业务来源不能替换原任务事实");
            canonicalEventId = originals.get(0).eventId(); duplicate = true;
        }
        try {
            jdbc.update("""
                INSERT INTO user_reward_task_progress (user_id,task_id,scope_key,window_key,rule_version,
                  progress_count,target_count,state,source_event_id,source_order_id,achieved_at)
                VALUES (?,'first_draw','global','lifetime',?,1,1,'ACHIEVED',?,?,?)
                """, event.getUserId(),FIRST_DRAW_RULE_VERSION,canonicalEventId,event.getOrderId(),event.getOccurredAt());
        } catch (DuplicateKeyException e) {
            // A later draw cannot increment or reset the lifetime qualification.
            if (progress(event.getUserId()) == null) throw e;
        }
        return duplicate ? "DUPLICATE" : "APPLIED";
    }

    private Progress progress(String userId) {
        List<Progress> values = jdbc.query("""
            SELECT source_order_id,progress_count,target_count,achieved_at FROM user_reward_task_progress
            WHERE user_id=? AND task_id='first_draw' AND scope_key='global' AND window_key='lifetime'
              AND state='ACHIEVED' AND progress_count=1 AND target_count=1 FOR UPDATE
            """, (rs,n) -> new Progress(rs.getString(1),rs.getInt(2),rs.getInt(3),rs.getLong(4)), userId);
        return values.isEmpty() ? null : values.get(0);
    }

    private static String factSql() {
        String table = DBContextHolder.getTBKey();
        if (table == null || !table.matches("[0-9]{3}")) throw new IllegalStateException("Missing user table route");
        return "SELECT a.user_id,o.user_id,a.order_id,a.activity_id,a.award_time FROM user_award_record_" + table
                + " a JOIN user_raffle_order_" + table + " o ON o.user_id=a.user_id AND o.order_id=a.order_id"
                + " AND o.activity_id=a.activity_id AND o.strategy_id=a.strategy_id"
                + " WHERE a.user_id=? AND o.order_state='used'";
    }

    public static void validate(TaskProgressEvent event) {
        if (event == null) throw invalid("任务事件不能为空");
        validateUser(event.getUserId());
        if (event.getEventId() == null || !event.getEventId().matches("[A-Za-z0-9_-]{1,80}")
                || !TaskProgressEvent.RAFFLE_DRAW_COMPLETED.equals(event.getEventType())
                || event.getOrderId() == null || event.getOrderId().isBlank() || event.getOrderId().length() > 12
                || event.getActivityId() == null || event.getActivityId() < 1 || event.getOccurredAt() < 1000
                || event.getOccurredAt() % 1000 != 0 || event.getResultVersion() != TaskProgressEvent.RESULT_VERSION)
            throw invalid("任务事件类型、范围或结果版本非法");
    }
    private static void validateUser(String userId) {
        if (userId == null || userId.isBlank() || userId.length() > 128) throw invalid("任务用户标识非法");
    }
    private static String fingerprint(TaskProgressEvent e) {
        // The event ID is excluded: a repaired envelope cannot count the same source twice.
        return hash(e.getUserId().length() + ":" + e.getUserId() + e.getEventType().length() + ":"
                + e.getEventType() + e.getOrderId().length() + ":" + e.getOrderId() + ":"
                + e.getActivityId() + ":" + e.getOccurredAt() + ":" + e.getResultVersion());
    }
    private static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static AppException invalid(String message) { return new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(),message); }
}
