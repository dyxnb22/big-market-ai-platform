package com.dyx.market.message.job.reward;

import com.dyx.market.trigger.api.IMarketRewardFulfillmentService;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.types.enums.ResponseCode;
import com.xxl.job.core.handler.annotation.XxlJob;
import io.micrometer.core.annotation.Timed;
import org.apache.dubbo.config.annotation.DubboReference;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/** 有界接续跨库领取意图；种子默认暂停，完成迁移与执行器注册核对后再启用。 */
@Component
public class RewardClaimReconcileJob {
    private final RedissonClient redis;

    @DubboReference(version = "1.0", check = false, injvm = false, retries = 0, timeout = 60000)
    private IMarketRewardFulfillmentService market;

    public RewardClaimReconcileJob(RedissonClient redis) { this.redis = redis; }

    @Timed(value = "RewardClaimReconcileJob_DB1")
    @XxlJob("RewardClaimReconcileJob_DB1")
    public void db1() throws InterruptedException { recover(1); }

    @Timed(value = "RewardClaimReconcileJob_DB2")
    @XxlJob("RewardClaimReconcileJob_DB2")
    public void db2() throws InterruptedException { recover(2); }

    private void recover(int dbIndex) throws InterruptedException {
        RLock lock = redis.getLock("big-market-RewardClaimReconcileJob-" + dbIndex);
        if (!lock.tryLock(0, TimeUnit.SECONDS)) return;
        try {
            Response<Integer> result = market.recover(dbIndex, 20);
            if (result == null || !ResponseCode.SUCCESS.getCode().equals(result.getCode()) || result.getData() == null)
                throw new IllegalStateException("Reward recovery batch was not confirmed");
        } finally {
            if (lock.isHeldByCurrentThread()) lock.unlock();
        }
    }
}
