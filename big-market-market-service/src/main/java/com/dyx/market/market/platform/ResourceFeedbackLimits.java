package com.dyx.market.market.platform;

import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/** One physical resource and one contributor share ceilings across all logical submissions. */
@Service
@ConditionalOnProperty(name = "platform.growth.storage-enabled", havingValue = "true")
public class ResourceFeedbackLimits {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    public record Publication(String scopeType, String scopeId, BigDecimal totalCredit,
                              BigDecimal dailyCredit, int expectedVersion, String evidence) {}
    public record Policy(String scopeType, String scopeId, BigDecimal totalCredit,
                         BigDecimal dailyCredit, int version) {}
    public record Locked(Policy resource, Policy contributor) {}
    public record Snapshot(Policy resource, Policy contributor, long dayStartsAt, long dayEndsAt) {}
    private record Exposure(BigDecimal total, BigDecimal day) {}
    private final PlatformStore store;

    public ResourceFeedbackLimits(PlatformStore store) { this.store = store; }

    public Object list() {
        return store.central(() -> store.jdbc.queryForList(
                "SELECT * FROM resource_feedback_limit ORDER BY scope_type,scope_id LIMIT 200"));
    }

    public Object publish(String actor, Publication command) {
        if (command == null || command.scopeType() == null || !List.of("RESOURCE", "CONTRIBUTOR").contains(command.scopeType())
                || command.expectedVersion() < 0) throw AssetCommands.invalid("回馈限额范围或版本非法");
        AssetCommands.identifier(command.scopeId(), "CONTRIBUTOR".equals(command.scopeType()) ? 32 : 64);
        AssetCommands.amount(command.totalCredit());
        AssetCommands.amount(command.dailyCredit());
        if (command.dailyCredit().signum() <= 0 || command.dailyCredit().compareTo(command.totalCredit()) > 0)
            throw AssetCommands.invalid("回馈单日限额须大于零且不超过累计限额");
        store.text(command.evidence(), 2000);
        return store.centralTransaction(() -> {
            Policy prior = lockPolicy(command.scopeType(), command.scopeId());
            if (prior.version() == command.expectedVersion() + 1
                    && prior.totalCredit().compareTo(command.totalCredit()) == 0
                    && prior.dailyCredit().compareTo(command.dailyCredit()) == 0) return prior;
            if (prior.version() != command.expectedVersion()) throw AssetCommands.invalid("回馈限额版本已变化");
            Exposure current = exposure(prior, dayBounds(System.currentTimeMillis()));
            if (current.total().compareTo(command.totalCredit()) > 0 || current.day().compareTo(command.dailyCredit()) > 0)
                throw AssetCommands.invalid("限额不能低于已确认回馈和原在途预留");
            store.jdbc.update("UPDATE resource_feedback_limit SET total_credit=?,daily_credit=?,version=version+1,actor=?,evidence=?,updated_at=? WHERE scope_type=? AND scope_id=?",
                    command.totalCredit(), command.dailyCredit(), actor, command.evidence(), System.currentTimeMillis(),
                    command.scopeType(), command.scopeId());
            store.audit(actor, "FEEDBACK_LIMIT", command.scopeId(), command.scopeType(), prior.version() + 1, command.evidence());
            return new Policy(command.scopeType(), command.scopeId(), command.totalCredit(), command.dailyCredit(), prior.version() + 1);
        });
    }

    /** Call before locking an intent or contribution row, inside its central transaction. */
    public Locked lock(String physicalId, String contributor) {
        return new Locked(lockPolicy("RESOURCE", physicalId), lockPolicy("CONTRIBUTOR", contributor));
    }

    public Snapshot reserve(Locked limits, BigDecimal maximum, long acceptedAt) {
        long[] day = dayBounds(acceptedAt);
        for (Policy policy : List.of(limits.resource(), limits.contributor())) {
            if (policy.version() == 0) return null;
            Exposure heldAndUsed = exposure(policy, day);
            if (heldAndUsed.total().add(maximum).compareTo(policy.totalCredit()) > 0
                    || heldAndUsed.day().add(maximum).compareTo(policy.dailyCredit()) > 0) return null;
        }
        return new Snapshot(limits.resource(), limits.contributor(), day[0], day[1]);
    }

    public void requirePublished(String physicalId, String contributor) {
        for (String[] scope : List.of(new String[]{"RESOURCE", physicalId}, new String[]{"CONTRIBUTOR", contributor})) {
            var rows = store.jdbc.queryForList("SELECT version FROM resource_feedback_limit WHERE scope_type=? AND scope_id=?", (Object[]) scope);
            if (rows.isEmpty() || PlatformStore.number(rows.get(0), "version") < 1)
                throw AssetCommands.invalid("开放正额回馈前须发布物理资源与贡献者的累计、单日限额");
        }
    }

    private Policy lockPolicy(String type, String id) {
        store.jdbc.update("INSERT INTO resource_feedback_limit (scope_type,scope_id,total_credit,daily_credit,version) VALUES (?,?,0,0,0) ON DUPLICATE KEY UPDATE scope_id=resource_feedback_limit.scope_id", type, id);
        Map<String, Object> row = store.jdbc.queryForMap("SELECT * FROM resource_feedback_limit WHERE scope_type=? AND scope_id=? FOR UPDATE", type, id);
        return new Policy(type, id, (BigDecimal) row.get("total_credit"), (BigDecimal) row.get("daily_credit"), (int) PlatformStore.number(row, "version"));
    }

    private Exposure exposure(Policy scope, long[] day) {
        // Locking reads include the preceding reservation committed while this caller waited for its policy lock.
        String column = "RESOURCE".equals(scope.scopeType()) ? "physical_id" : "contributor";
        var intents = store.jdbc.queryForList("SELECT state,maximum_credit,confirmed_credit,accepted_at FROM resource_feedback_intent WHERE "
                + column + "=? AND state IN ('HELD','CLAIMED') FOR UPDATE", scope.scopeId());
        BigDecimal total = BigDecimal.ZERO, daily = BigDecimal.ZERO;
        for (var intent : intents) {
            BigDecimal amount = "HELD".equals(intent.get("state")) || intent.get("confirmed_credit") == null
                    ? (BigDecimal) intent.get("maximum_credit") : (BigDecimal) intent.get("confirmed_credit");
            total = total.add(amount);
            long accepted = PlatformStore.number(intent, "accepted_at");
            if (accepted >= day[0] && accepted < day[1]) daily = daily.add(amount);
        }
        return new Exposure(total, daily);
    }

    private static long[] dayBounds(long time) {
        var day = Instant.ofEpochMilli(time).atZone(ZONE).toLocalDate();
        return new long[]{day.atStartOfDay(ZONE).toInstant().toEpochMilli(), day.plusDays(1).atStartOfDay(ZONE).toInstant().toEpochMilli()};
    }
}
