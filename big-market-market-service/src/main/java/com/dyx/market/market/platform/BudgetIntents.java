package com.dyx.market.market.platform;

import com.dyx.market.market.reward.RewardClaim;
import com.dyx.market.market.reward.RewardRepository;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Central budget holds precede paid play, accepted contributions and bounded campaigns. */
@Service
public class BudgetIntents {
    private final PlatformStore store;
    public BudgetIntents(PlatformStore store){this.store=store;}
    public boolean hold(String id,String user,RewardRepository.Rule rule,BigDecimal maximum){
        AssetCommands.identifier(id,64);AssetCommands.identifier(user,32);AssetCommands.amount(maximum);
        String hash=fingerprint(user,rule,maximum);
        return store.centralTransaction(()->{
            lockBudget(rule.budgetId());
            var old=store.jdbc.queryForList("SELECT * FROM platform_reward_intent WHERE intent_id=? FOR UPDATE",id);
            if(!old.isEmpty()){
                if(!hash.equals(old.get(0).get("input_hash")))throw AssetCommands.invalid("原奖励意图内容不能改变");
                return !"RELEASED".equals(old.get(0).get("state"));
            }
            if(store.jdbc.update("UPDATE reward_budget SET held_credit=held_credit+? WHERE budget_id=? AND state='OPEN' AND held_credit+used_credit+?<=total_credit",maximum,rule.budgetId(),maximum)!=1)return false;
            store.jdbc.update("INSERT INTO platform_reward_intent (intent_id,user_id,budget_id,input_hash,maximum_credit,rule_snapshot,state,accepted_at) VALUES (?,?,?,?,?,?,'HELD',?)",id,user,rule.budgetId(),hash,maximum,store.encode(rule),System.currentTimeMillis());
            return true;
        });
    }
    public void transfer(String id,RewardClaim claim){
        store.centralTransaction(()->{
            lockBudget(claim.getBudgetId());Map<String,Object> value=required(id);
            if(!claim.getUserId().equals(value.get("user_id"))||!claim.getBudgetId().equals(value.get("budget_id"))||claim.getRewardCredit().compareTo((BigDecimal)value.get("maximum_credit"))>0)throw AssetCommands.invalid("奖励事实超过原预算意图");
            if("CONVERTED".equals(value.get("state"))){if(!claim.getClaimId().equals(value.get("claim_id")))throw AssetCommands.invalid("预算意图已关联其他领取");return null;}
            if(!"HELD".equals(value.get("state")))throw AssetCommands.invalid("原预算意图已释放");
            BigDecimal unused=((BigDecimal)value.get("maximum_credit")).subtract(claim.getRewardCredit());
            if(store.jdbc.update("UPDATE reward_budget SET held_credit=held_credit-? WHERE budget_id=? AND held_credit>=?",unused,claim.getBudgetId(),unused)!=1)throw new IllegalStateException("Reward intent budget mismatch");
            store.jdbc.update("INSERT INTO reward_budget_reservation (operation_id,user_id,claim_id,budget_id,reward_credit,out_business_no,trade_name,state) VALUES (?,?,?,?,?,?,'TASK_REWARD','HELD')",claim.getOperationId(),claim.getUserId(),claim.getClaimId(),claim.getBudgetId(),claim.getRewardCredit(),claim.getOutBusinessNo());
            store.jdbc.update("UPDATE platform_reward_intent SET state='CONVERTED',claim_id=? WHERE intent_id=? AND state='HELD'",claim.getClaimId(),id);return null;
        });
    }
    public void release(String id){
        var rows=store.central(()->store.jdbc.queryForList("SELECT budget_id FROM platform_reward_intent WHERE intent_id=?",id));
        if(rows.isEmpty())return;
        store.centralTransaction(()->{
            lockBudget((String)rows.get(0).get("budget_id"));var value=required(id);
            if(!"HELD".equals(value.get("state")))return null;
            BigDecimal maximum=(BigDecimal)value.get("maximum_credit");
            if(store.jdbc.update("UPDATE reward_budget SET held_credit=held_credit-? WHERE budget_id=? AND held_credit>=?",maximum,value.get("budget_id"),maximum)!=1)throw new IllegalStateException("Reward intent release mismatch");
            store.jdbc.update("UPDATE platform_reward_intent SET state='RELEASED' WHERE intent_id=? AND state='HELD'",id);return null;
        });
    }
    public void releaseOriginal(String id,String user,RewardRepository.Rule rule,BigDecimal maximum){
        String hash=fingerprint(user,rule,maximum);
        store.centralTransaction(()->{
            lockBudget(rule.budgetId());var old=store.jdbc.queryForList("SELECT * FROM platform_reward_intent WHERE intent_id=? FOR UPDATE",id);
            if(old.isEmpty())store.jdbc.update("INSERT INTO platform_reward_intent (intent_id,user_id,budget_id,input_hash,maximum_credit,rule_snapshot,state,accepted_at) VALUES (?,?,?,?,?,?,'RELEASED',?)",id,user,rule.budgetId(),hash,maximum,store.encode(rule),System.currentTimeMillis());
            else{if(!hash.equals(old.get(0).get("input_hash")))throw AssetCommands.invalid("原预算取消内容冲突");release(id);}return null;
        });
    }
    private void lockBudget(String budget){if(store.jdbc.queryForList("SELECT budget_id FROM reward_budget WHERE budget_id=? FOR UPDATE",budget).size()!=1)throw AssetCommands.invalid("奖励预算未发布");}
    private String fingerprint(String user,RewardRepository.Rule rule,BigDecimal maximum){return PlatformStore.hash(store.encode(List.of(user,rule.version(),rule.title(),rule.budgetId(),AssetCommands.amount(rule.amount()).toPlainString(),AssetCommands.amount(maximum).toPlainString())));}
    private Map<String,Object> required(String id){var rows=store.jdbc.queryForList("SELECT * FROM platform_reward_intent WHERE intent_id=? FOR UPDATE",id);if(rows.size()!=1)throw AssetCommands.invalid("原奖励预算意图不存在");return rows.get(0);}
}
