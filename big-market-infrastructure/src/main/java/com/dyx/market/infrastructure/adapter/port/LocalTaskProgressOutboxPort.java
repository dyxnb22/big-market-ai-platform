package com.dyx.market.infrastructure.adapter.port;

import com.dyx.market.types.util.JsonUtils;
import com.dyx.market.domain.award.model.entity.UserAwardRecordEntity;
import com.dyx.market.domain.reward.model.TaskProgressEvent;
import com.dyx.market.domain.reward.port.ITaskProgressOutboxPort;
import com.dyx.market.infrastructure.dao.ITaskDao;
import com.dyx.market.infrastructure.dao.po.Task;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.types.common.OrderIdGenerator;
import com.dyx.market.types.event.BaseEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Date;
import javax.sql.DataSource;

/** Delivery uses the existing bounded SendMessageTaskJob; it never publishes before commit. */
@Component
public class LocalTaskProgressOutboxPort implements ITaskProgressOutboxPort, InitializingBean {
    private final ITaskDao tasks;
    private final JdbcTemplate jdbc;
    @Value("${rewards.tasks.events-enabled:false}") private boolean enabled;
    @Value("${rewards.tasks.storage-enabled:false}") private boolean storageEnabled;

    public LocalTaskProgressOutboxPort(ITaskDao tasks, @Qualifier("mysqlDataSource") DataSource source) {
        this.tasks = tasks;
        this.jdbc = new JdbcTemplate(source);
    }

    private record SavedAward(String userId, String orderId, long activityId, long occurredAt) { }

    @Override public void afterPropertiesSet() {
        if (enabled && !storageEnabled) throw new IllegalStateException("Enable task progress storage before producing events");
    }

    @Override
    public void appendRaffleCompleted(UserAwardRecordEntity award) {
        if (!enabled) return;
        String db = DBContextHolder.getDBKey();
        if (!TransactionSynchronizationManager.isActualTransactionActive() || db == null
                || "db00".equals(db) || "00".equals(db))
            throw new IllegalStateException("Task progress Outbox requires the award's user transaction");
        if (award == null || award.getUserId() == null || award.getUserId().isBlank()
                || award.getUserId().length() > 128 || award.getOrderId() == null
                || award.getOrderId().isBlank() || award.getOrderId().length() > 12
                || award.getActivityId() == null || award.getActivityId() < 1
                || award.getAwardTime() == null || award.getAwardTime().getTime() < 1000)
            throw new IllegalArgumentException("Incomplete raffle task progress fact");
        String table = DBContextHolder.getTBKey();
        if (table == null || !table.matches("[0-9]{3}"))
            throw new IllegalStateException("Task progress Outbox requires the award's table route");
        // Read our own insert: DATETIME(0) may round or truncate fractional seconds.
        // The persisted owner's time is authoritative, independently of the SQL mode.
        var facts = jdbc.query("SELECT user_id,order_id,activity_id,award_time FROM user_award_record_" + table
                        + " WHERE user_id=? AND order_id=?",
                (rs,n) -> new SavedAward(rs.getString(1),rs.getString(2),rs.getLong(3),rs.getTimestamp(4).getTime()),
                award.getUserId(),award.getOrderId());
        if (facts.size() != 1 || !award.getUserId().equals(facts.get(0).userId())
                || !award.getOrderId().equals(facts.get(0).orderId())
                || award.getActivityId() != facts.get(0).activityId()
                || facts.get(0).occurredAt() < 1000 || facts.get(0).occurredAt() % 1000 != 0)
            throw new IllegalStateException("Task progress Outbox requires the canonical saved award");
        String id = OrderIdGenerator.generate(11);
        TaskProgressEvent data = TaskProgressEvent.builder().eventId(id)
                .eventType(TaskProgressEvent.RAFFLE_DRAW_COMPLETED).userId(award.getUserId())
                .orderId(award.getOrderId()).activityId(award.getActivityId())
                .occurredAt(facts.get(0).occurredAt())
                .resultVersion(TaskProgressEvent.RESULT_VERSION).build();
        String payload = JsonUtils.toJSONString(BaseEvent.EventMessage.<TaskProgressEvent>builder()
                .id(id).timestamp(new Date()).data(data).build());
        if (payload.length() > 512) throw new IllegalArgumentException("Task progress envelope exceeds Outbox capacity");
        Task task = new Task();
        task.setUserId(award.getUserId()); task.setTopic(TaskProgressEvent.TOPIC);
        task.setMessageId(id); task.setMessage(payload); task.setState("create");
        tasks.insert(task);
    }
}
