package com.dyx.market.domain.rebate.adapter.port;

import com.dyx.market.domain.rebate.model.entity.CalendarSignRewardSnapshot;

/** 必须在已选用户分片的领取事务中调用；P 仅记录快照，SKU 追加原返利 Outbox。 */
public interface ICalendarSignSnapshotPort {
    void stage(CalendarSignRewardSnapshot snapshot);
}
