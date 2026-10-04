package com.dyx.market.chatbot.invocation;

import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import java.util.List;

/** Authenticated IDs only; user and Key counters share a Redis hash slot and one Lua decision. */
@Component
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
public class AiAdmissionGuard {
    public static final class Denied extends RuntimeException {
        private final int status;private final int retryAfter;
        Denied(int status,int retryAfter){super(status==429?"调用频率超过上限":"共享限流暂不可用");this.status=status;this.retryAfter=retryAfter;}
        public int status(){return status;}public int retryAfter(){return retryAfter;}
    }
    private static final String SCRIPT="""
        local user=tonumber(redis.call('GET',KEYS[1]) or '0')
        local key=tonumber(redis.call('GET',KEYS[2]) or '0')
        if user>=tonumber(ARGV[1]) or key>=tonumber(ARGV[2]) then return 0 end
        redis.call('INCR',KEYS[1]);if redis.call('PTTL',KEYS[1])<0 then redis.call('PEXPIRE',KEYS[1],60000) end
        redis.call('INCR',KEYS[2]);if redis.call('PTTL',KEYS[2])<0 then redis.call('PEXPIRE',KEYS[2],60000) end
        return 1
        """;
    private final RedissonClient redis;private final int userLimit,keyLimit;
    public AiAdmissionGuard(RedissonClient redis,@Value("${chatbot.admission.user-per-minute:60}") int userLimit,
            @Value("${chatbot.admission.key-per-minute:30}") int keyLimit){
        if(userLimit<1||keyLimit<1)throw new IllegalArgumentException("Admission bounds must be positive");
        this.redis=redis;this.userLimit=userLimit;this.keyLimit=keyLimit;
    }
    public void admit(AiIdentity.Principal user) {
        String prefix="bm:ai:rate:{"+user.userId()+"}:";
        String key=user.key()==null?"web":user.key().getKeyId();
        Number accepted;
        try {accepted=redis.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE,SCRIPT,RScript.ReturnType.INTEGER,
                List.of(prefix+"user",prefix+"key:"+key),Integer.toString(userLimit),Integer.toString(keyLimit));}
        catch(Exception e){throw new Denied(503,5);}
        if(accepted==null||accepted.intValue()!=1)throw new Denied(429,60);
    }
}
