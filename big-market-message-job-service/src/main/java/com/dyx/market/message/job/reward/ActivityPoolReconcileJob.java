package com.dyx.market.message.job.reward;

import com.dyx.market.trigger.api.IMarketActivityPoolService;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.types.enums.ResponseCode;
import com.xxl.job.core.handler.annotation.XxlJob;
import org.apache.dubbo.config.annotation.DubboReference;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;
import java.util.concurrent.TimeUnit;

@Component
public class ActivityPoolReconcileJob {
    private final RedissonClient redis;
    @DubboReference(version = "1.0", check = false, injvm = false, retries = 0, timeout = 60000)
    private IMarketActivityPoolService market;
    public ActivityPoolReconcileJob(RedissonClient redis) { this.redis = redis; }
    @XxlJob("ActivityPoolReconcileJob")
    public void recover() throws InterruptedException {
        var lock = redis.getLock("big-market-ActivityPoolReconcileJob");
        if (!lock.tryLock(0, TimeUnit.SECONDS)) return;
        try {
            Response<Integer> response = market.recover(20);
            if (response == null || !ResponseCode.SUCCESS.getCode().equals(response.getCode()) || response.getData() == null)
                throw new IllegalStateException("Pool recovery batch is not confirmed");
        } finally { if (lock.isHeldByCurrentThread()) lock.unlock(); }
    }
}
