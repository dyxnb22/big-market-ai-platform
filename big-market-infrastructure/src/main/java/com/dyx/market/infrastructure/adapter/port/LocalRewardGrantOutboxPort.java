package com.dyx.market.infrastructure.adapter.port;

import com.dyx.market.types.util.JsonUtils;
import com.dyx.market.domain.reward.model.RewardGrantMessage;
import com.dyx.market.domain.reward.port.IRewardGrantOutboxPort;
import com.dyx.market.infrastructure.dao.ITaskDao;
import com.dyx.market.infrastructure.dao.po.Task;
import com.dyx.market.types.common.OrderIdGenerator;
import com.dyx.market.types.event.BaseEvent;
import org.springframework.stereotype.Component;

import java.util.Date;

@Component
public class LocalRewardGrantOutboxPort implements IRewardGrantOutboxPort {
    private final ITaskDao taskDao;

    public LocalRewardGrantOutboxPort(ITaskDao taskDao) {
        this.taskDao = taskDao;
    }

    @Override
    public void append(RewardGrantMessage message) {
        String messageId = OrderIdGenerator.generate(11);
        BaseEvent.EventMessage<RewardGrantMessage> event = BaseEvent.EventMessage.<RewardGrantMessage>builder()
                .id(messageId).timestamp(new Date()).data(message).build();
        Task task = new Task();
        task.setUserId(message.getUserId());
        task.setTopic(RewardGrantMessage.TOPIC);
        task.setMessageId(messageId);
        task.setMessage(JsonUtils.toJSONString(event));
        task.setState("create");
        taskDao.insert(task);
    }
}
