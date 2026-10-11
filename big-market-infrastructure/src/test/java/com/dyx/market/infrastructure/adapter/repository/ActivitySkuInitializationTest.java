package com.dyx.market.infrastructure.adapter.repository;

import com.dyx.market.infrastructure.dao.IRaffleActivitySkuDao;
import com.dyx.market.infrastructure.dao.po.RaffleActivitySku;
import com.dyx.market.infrastructure.redis.IRedisService;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class ActivitySkuInitializationTest {
    @Mock private IRedisService redisService;
    @Mock private IRaffleActivitySkuDao raffleActivitySkuDao;
    @Mock private ActivitySkuStockCacheSupport activitySkuStockCacheSupport;
    @InjectMocks private ActivityQuerySupport queries;

    @Test public void missingAtomicCounterReturningZeroLoadsNewSkuStock() {
        var sku = new RaffleActivitySku();
        sku.setSku(900000001L); sku.setActivityId(900000002L);
        sku.setActivityCountId(900000003L); sku.setStockCount(3); sku.setStockCountSurplus(3);
        when(raffleActivitySkuDao.queryActivitySku(sku.getSku())).thenReturn(sku);
        // Redisson returns primitive zero for an absent RAtomicLong, not null.
        var value = new AtomicLong(0);
        String key = "activity_sku_stock_count_key_" + sku.getSku();
        when(redisService.isExists(key)).thenReturn(false);
        when(redisService.getAtomicLong(key)).thenAnswer(call -> value.get());
        doAnswer(call -> { value.compareAndSet(0, call.getArgument(1, Integer.class)); return null; })
                .when(activitySkuStockCacheSupport).cacheActivitySkuStockCount(key, 3);
        assertEquals(Integer.valueOf(3), queries.queryActivitySku(sku.getSku()).getStockCountSurplus());
    }

    @Test public void concurrentOrRepeatedWarmupNeverReplenishesAnExistingCounter() {
        Map<String, String> values = new HashMap<>();
        RedissonClient redisson = mock(RedissonClient.class);
        @SuppressWarnings("unchecked") RBucket<String> bucket = mock(RBucket.class);
        String key = "activity_sku_stock_count_key_900000001";
        when(redisson.<String>getBucket(key, StringCodec.INSTANCE)).thenReturn(bucket);
        when(bucket.setIfAbsent("3")).thenAnswer(call -> values.putIfAbsent(key, "3") == null);
        var cache = new ActivitySkuStockCacheSupport();
        ReflectionTestUtils.setField(cache, "redissonClient", redisson);
        ReflectionTestUtils.setField(cache, "redisService", redisService);
        when(redisService.isExists(key)).thenAnswer(call -> values.containsKey(key));
        cache.cacheActivitySkuStockCount(key, 3);
        assertEquals("3", values.get(key));
        values.put(key, "1"); cache.cacheActivitySkuStockCount(key, 3);
        assertEquals("1", values.get(key));
        values.put(key, "0"); cache.cacheActivitySkuStockCount(key, 3);
        assertEquals("0", values.get(key));
        verify(redisService, never()).setAtomicLong(anyString(), anyLong());
    }
}
