import com.alibaba.fastjson.JSON;
import com.dyx.market.chatbot.invocation.AiAdmissionGuard;
import com.dyx.market.chatbot.invocation.AiIdentity;
import com.dyx.market.trigger.api.dto.ApiKeyPolicyDTO;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.redisson.config.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Independent entry objects and connections contend against actual isolated Redis. */
public class SharedAdmissionProbe {
    private static RedissonClient client() {
        Config config = new Config();
        config.setNettyThreads(2).setThreads(2);
        config.useSingleServer().setAddress(System.getenv("PROBE_REDIS_ADDRESS"))
                .setConnectionMinimumIdleSize(1).setConnectionPoolSize(4).setRetryAttempts(0).setTimeout(1500);
        return Redisson.create(config);
    }
    private static int decision(AiAdmissionGuard guard, AiIdentity.Principal identity) {
        try { guard.admit(identity); return 200; }
        catch (AiAdmissionGuard.Denied denied) { return denied.status(); }
    }
    private static List<Integer> contend(AiAdmissionGuard a, AiAdmissionGuard b, String user, String key, int count) throws Exception {
        var policy = ApiKeyPolicyDTO.builder().userId(user).keyId(key).build();
        var identity = new AiIdentity.Principal(user, policy);
        var pool = Executors.newFixedThreadPool(10);
        try {
            var futures = new ArrayList<java.util.concurrent.Future<Integer>>();
            for (int i = 0; i < count; i++) { final int n = i; futures.add(pool.submit(() -> decision(n % 2 == 0 ? a : b, identity))); }
            var result = new ArrayList<Integer>();
            for (var future : futures) result.add(future.get(10, TimeUnit.SECONDS));
            return result;
        } finally { pool.shutdownNow(); }
    }
    public static void main(String[] args) throws Exception {
        RedissonClient first = client(), second = client();
        String user = System.getenv("PROBE_USER"), prefix = "bm:ai:rate:{" + user + "}:";
        String[] keys = { prefix + "user", prefix + "key:a", prefix + "key:b" };
        try {
            var a = new AiAdmissionGuard(first, 60, 30); var b = new AiAdmissionGuard(second, 60, 30);
            var one = contend(a, b, user, "a", 100); var two = contend(a, b, user, "b", 50);
            long ttl = first.getKeys().remainTimeToLive(keys[0]);
            String consumed = first.<String>getBucket(keys[0], StringCodec.INSTANCE).get();
            first.getKeys().delete(keys[0]);
            first.getList(keys[0], StringCodec.INSTANCE).add("isolated fault");
            int failure = decision(b, new AiIdentity.Principal(user, ApiKeyPolicyDTO.builder().userId(user).keyId("a").build()));
            System.out.println("RESULT " + JSON.toJSONString(Map.of("first", one, "second", two, "userConsumed", consumed, "ttlMs", ttl, "redisFailureStatus", failure)));
        } finally { first.getKeys().delete(keys); first.shutdown(); second.shutdown(); }
    }
}
