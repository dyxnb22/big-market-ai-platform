package com.dyx.market.market.platform;

import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Operator queries and deliberate resumption of an existing owner workflow. */
@Service
@ConditionalOnProperty(name = "platform.growth.storage-enabled", havingValue = "true")
public class PlatformOperationsService {
    private final PlatformStore store;
    public PlatformOperationsService(PlatformStore store) { this.store = store; }

    public Object dashboard() {
        return store.central(() -> Map.of(
                "budgets", store.jdbc.queryForList("SELECT * FROM reward_budget ORDER BY budget_id LIMIT 100"),
                "rules", store.jdbc.queryForList("SELECT * FROM reward_rule ORDER BY rule_id,version DESC LIMIT 100"),
                "campaigns", store.jdbc.queryForList("SELECT * FROM growth_campaign ORDER BY starts_at DESC LIMIT 50"),
                "channels", store.jdbc.queryForList("SELECT * FROM growth_channel ORDER BY starts_at DESC LIMIT 50"),
                "themes", store.jdbc.queryForList("SELECT * FROM contribution_theme ORDER BY starts_at DESC LIMIT 50"),
                "products", store.jdbc.queryForList("SELECT * FROM resource_product ORDER BY product_id,version DESC LIMIT 50")));
    }

    public Object audit(long before) {
        return store.central(() -> store.jdbc.queryForList("SELECT * FROM platform_audit WHERE audit_id<? ORDER BY audit_id DESC LIMIT 100", before));
    }

    public Object recovery() {
        var result = new LinkedHashMap<String, Object>();
        result.put("central", store.central(() -> store.jdbc.queryForList("SELECT * FROM workflow_recovery ORDER BY manual_pending DESC,next_at LIMIT 100")));
        for (int db = 1; db <= 2; db++) {
            final int database = db;
            result.put("gamesDB" + db, DBRouterTemplate.executeOnDb(store.router(), database, () -> store.jdbc.queryForList(
                    "SELECT r.*,g.user_id,g.state FROM workflow_recovery r JOIN user_game g ON g.game_id=r.object_id WHERE r.recovery_owner='GAME' ORDER BY r.manual_pending DESC,r.next_at LIMIT 100")));
        }
        return result;
    }

    public Object resume(String actor, PlatformCommands.Resume command) {
        PlatformPublicationPolicy.require(command);
        if (command.owner() == null || !Set.of("GAME", "CODE", "INVITE", "CONTRIBUTION", "FEEDBACK", "EXCHANGE").contains(command.owner())) throw AssetCommands.invalid("未知恢复 Owner");
        AssetCommands.identifier(command.objectId(), 64); store.text(command.evidence(), 1800);
        if ("GAME".equals(command.owner())) {
            AssetCommands.identifier(command.userId(), 32);
            if (store.user(command.userId(), () -> store.jdbc.queryForList("SELECT game_id FROM user_game WHERE user_id=? AND game_id=?", command.userId(), command.objectId())).isEmpty()) throw AssetCommands.invalid("原游戏来源不存在");
        }
        store.centralTransaction(() -> {
            store.audit(actor, "RECOVERY", command.objectId(), "RESUME", 1, command.owner() + " " + command.evidence());
            return null;
        });
        // Never switch the data source inside an already active transaction.
        if ("GAME".equals(command.owner())) store.user(command.userId(), () -> { store.recoveryDone("GAME", command.objectId()); return null; });
        else store.central(() -> { store.recoveryDone(command.owner(), command.objectId()); return null; });
        return Map.of("resumed", true);
    }
}
