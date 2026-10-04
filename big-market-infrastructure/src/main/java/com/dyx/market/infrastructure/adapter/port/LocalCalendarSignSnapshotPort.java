package com.dyx.market.infrastructure.adapter.port;

import com.dyx.market.domain.rebate.adapter.port.ICalendarSignSnapshotPort;
import com.dyx.market.domain.rebate.adapter.port.IRebateTaskOutboxPort;
import com.dyx.market.domain.rebate.event.SendRebateMessageEvent;
import com.dyx.market.domain.rebate.model.entity.CalendarSignRewardSnapshot;
import com.dyx.market.domain.rebate.model.entity.TaskEntity;
import com.dyx.market.domain.rebate.model.valobj.TaskStateVO;
import com.dyx.market.infrastructure.dao.IUserBehaviorRebateOrderDao;
import com.dyx.market.infrastructure.dao.po.UserBehaviorRebateOrder;
import com.dyx.market.types.common.OrderIdGenerator;
import com.dyx.market.types.event.BaseEvent;
import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.List;

/** 新随机签到保留旧返利事实和 SKU 消息；P 由预算领取 Outbox 授予，不再发送旧 P 消息。 */
@Component
public class LocalCalendarSignSnapshotPort implements ICalendarSignSnapshotPort {
    private final IUserBehaviorRebateOrderDao orders;
    private final IRebateTaskOutboxPort outbox;
    private final SendRebateMessageEvent events;
    private final IDBRouterStrategy router;

    public LocalCalendarSignSnapshotPort(IUserBehaviorRebateOrderDao orders,
            IRebateTaskOutboxPort outbox, SendRebateMessageEvent events, IDBRouterStrategy router) {
        this.orders = orders;
        this.outbox = outbox;
        this.events = events;
        this.router = router;
    }

    @Override
    public void stage(CalendarSignRewardSnapshot snapshot) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Sign snapshot must join the claim transaction");
        ensure(snapshot, "integral", snapshot.getCredit().stripTrailingZeros().toPlainString());
        if (snapshot.getQuotaSku() == null) return;
        if (ensure(snapshot, "sku", String.valueOf(snapshot.getQuotaSku()))) {
            SendRebateMessageEvent.RebateMessage message = SendRebateMessageEvent.RebateMessage.builder()
                    .userId(snapshot.getUserId()).rebateType("sku").rebateConfig(String.valueOf(snapshot.getQuotaSku()))
                    .bizId(snapshot.getUserId() + "_sku_" + snapshot.getDay()).build();
            BaseEvent.EventMessage<SendRebateMessageEvent.RebateMessage> event = events.buildEventMessage(message);
            TaskEntity task = new TaskEntity();
            task.setUserId(snapshot.getUserId());
            task.setTopic(events.topic());
            task.setMessageId(event.getId());
            task.setMessage(event);
            task.setState(TaskStateVO.create);
            outbox.insert(task);
        }
    }

    private boolean ensure(CalendarSignRewardSnapshot snapshot, String type, String value) {
        return DBRouterTemplate.executeOnShard(router, snapshot.getUserId(), () -> ensureOnShard(snapshot, type, value));
    }

    private boolean ensureOnShard(CalendarSignRewardSnapshot snapshot, String type, String value) {
        UserBehaviorRebateOrder order = new UserBehaviorRebateOrder();
        order.setUserId(snapshot.getUserId());
        order.setOrderId(OrderIdGenerator.generate(12));
        order.setBehaviorType("sign");
        order.setRebateDesc("签到奖励快照");
        order.setRebateType(type);
        order.setRebateConfig(value);
        order.setOutBusinessNo(snapshot.getDay());
        order.setBizId(snapshot.getUserId() + "_" + type + "_" + snapshot.getDay());
        try {
            orders.insert(order);
            return true;
        } catch (DuplicateKeyException e) {
            List<UserBehaviorRebateOrder> rows = orders.queryOrderByOutBusinessNo(order);
            boolean matches = rows != null && rows.stream().anyMatch(existing ->
                    snapshot.getUserId().equals(existing.getUserId()) && order.getBizId().equals(existing.getBizId())
                    && "sign".equals(existing.getBehaviorType()) && type.equals(existing.getRebateType())
                    && new BigDecimal(value).compareTo(new BigDecimal(existing.getRebateConfig())) == 0);
            if (!matches) throw new IllegalStateException("Existing sign rebate differs from accepted snapshot", e);
            return false;
        }
    }
}
