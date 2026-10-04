package com.dyx.market.market.platform;

import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;
import static com.dyx.market.market.platform.PlatformPublicationPolicy.*;

@Service
@ConditionalOnProperty(name = "platform.growth.storage-enabled", havingValue = "true")
public class RewardPublicationService {
    private static final Set<String> TASKS = Set.of("first_model_use", "first_game", "game_prize", "contribution",
            "campaign_code", "invite_contributor", "invite_inviter", "resource_feedback");
    private final PlatformStore store;
    public RewardPublicationService(PlatformStore store) { this.store = store; }

    public Object budget(String actor, PlatformCommands.Budget command) {
        require(command); AssetCommands.identifier(command.budgetId(), 32);
        AssetCommands.amount(command.totalCredit()); state(command.state()); store.text(command.evidence(), 2000);
        String budgetState = "ACTIVE".equals(command.state()) ? "OPEN" : "PAUSED";
        return store.centralTransaction(() -> {
            store.jdbc.update("INSERT IGNORE INTO reward_budget (budget_id,total_credit,state) VALUES (?,?,?)", command.budgetId(), command.totalCredit(), budgetState);
            if (store.jdbc.update("UPDATE reward_budget SET total_credit=?,state=? WHERE budget_id=? AND used_credit+held_credit<=?",
                    command.totalCredit(), budgetState, command.budgetId(), command.totalCredit()) != 1)
                throw AssetCommands.invalid("预算不能低于已用和在途持有");
            store.audit(actor, "BUDGET", command.budgetId(), "PUBLISH", 0, command.evidence());
            return Map.of("published", true);
        });
    }

    public Object rule(String actor, PlatformCommands.Rule command) {
        require(command);
        if (command.taskId() == null || !TASKS.contains(command.taskId()) || command.version() < 1
                || AssetCommands.amount(command.amount()).signum() == 0) throw AssetCommands.invalid("奖励类型、版本或数量非法");
        AssetCommands.identifier(command.budgetId(), 32); store.text(command.title(), 128); state(command.state());
        return store.centralTransaction(() -> {
            var old = store.jdbc.queryForList("SELECT * FROM reward_rule WHERE rule_id=? AND version=? FOR UPDATE", command.taskId(), command.version());
            if (old.isEmpty()) {
                store.jdbc.update("INSERT INTO reward_rule (rule_id,version,title,budget_id,reward_credit,state) VALUES (?,?,?,?,?,?)",
                        command.taskId(), command.version(), command.title(), command.budgetId(), command.amount(), command.state());
            } else {
                var value = old.get(0);
                if (!command.budgetId().equals(value.get("budget_id")) || command.amount().compareTo((BigDecimal) value.get("reward_credit")) != 0
                        || !command.title().equals(value.get("title"))) throw AssetCommands.invalid("奖励版本不可改写，请发布新版本");
                store.jdbc.update("UPDATE reward_rule SET state=? WHERE rule_id=? AND version=?", command.state(), command.taskId(), command.version());
            }
            store.audit(actor, "RULE", command.taskId(), command.state(), command.version(), command.title());
            return Map.of("published", true);
        });
    }
}
