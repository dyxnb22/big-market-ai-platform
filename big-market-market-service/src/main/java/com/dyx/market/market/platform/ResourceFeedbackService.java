package com.dyx.market.market.platform;
import com.dyx.market.market.reward.RewardRepository;
import com.dyx.market.trigger.api.dto.ResourceFeedbackRequestDTO;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
@Service
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
public class ResourceFeedbackService {
    private final PlatformStore store;private final BudgetIntents budgets;private final OwnerRewardService rewards;private final ResourceFeedbackLimits limits;
    public ResourceFeedbackService(PlatformStore store,BudgetIntents budgets,OwnerRewardService rewards,ResourceFeedbackLimits limits){this.store=store;this.budgets=budgets;this.rewards=rewards;this.limits=limits;}
    public boolean reserve(ResourceFeedbackRequestDTO r){return accept(r,false);}
    public boolean cancel(ResourceFeedbackRequestDTO r){return accept(r,true);}
    private boolean accept(ResourceFeedbackRequestDTO r,boolean cancelled){
        if(r==null||r.getMaximumTokens()<1||r.getMaximumTokens()>1008192)throw AssetCommands.invalid("资源回馈预留上界非法");AssetCommands.identifier(r.getInvocationId(),64);AssetCommands.identifier(r.getUserId(),32);AssetCommands.identifier(r.getResourceId(),64);
        return store.centralTransaction(()->{
            var resources=store.jdbc.queryForList("SELECT * FROM contributed_resource WHERE resource_id=?",r.getResourceId());if(resources.isEmpty())throw AssetCommands.invalid("授权资源不存在");var identity=resources.get(0);
            var ceilings=limits.lock((String)identity.get("physical_id"),(String)identity.get("user_id"));
            var resource=store.jdbc.queryForMap("SELECT * FROM contributed_resource WHERE resource_id=? FOR UPDATE",r.getResourceId());
            var original=store.jdbc.queryForList("SELECT * FROM resource_feedback_intent WHERE invocation_id=? FOR UPDATE",r.getInvocationId());
            if(!original.isEmpty()){
                var old=original.get(0);if(!r.getUserId().equals(old.get("user_id"))||!r.getResourceId().equals(old.get("resource_id"))||r.getMaximumTokens()!=PlatformStore.number(old,"maximum_tokens")||r.getAcceptedAt()!=PlatformStore.number(old,"accepted_at"))throw AssetCommands.invalid("原资源回馈意图不能替换");
                if(cancelled&&"HELD".equals(old.get("state"))){budgets.release((String)old.get("reward_intent"));store.jdbc.update("UPDATE resource_feedback_intent SET state='CANCELLED',confirmed_credit=0 WHERE invocation_id=? AND state='HELD'",r.getInvocationId());}
                return !"CANCELLED".equals(old.get("state"))&&!cancelled;
            }
            String contributor=(String)resource.get("user_id"),intent="fb_"+r.getInvocationId();
            boolean eligible=!r.getUserId().equals(contributor)&&store.jdbc.queryForList("SELECT invitee FROM user_invitation WHERE (invitee=? AND inviter=?) OR (invitee=? AND inviter=?)",r.getUserId(),contributor,contributor,r.getUserId()).isEmpty();
            var base=store.decode((String)resource.get("feedback_rule"),RewardRepository.Rule.class);if(base==null)throw AssetCommands.invalid("资源回馈规则尚未发布");BigDecimal rate=(BigDecimal)resource.get("feedback_rate"),maximum=eligible?rate.multiply(BigDecimal.valueOf(r.getMaximumTokens())).divide(new BigDecimal("1000000"),6,RoundingMode.CEILING):BigDecimal.ZERO;
            var rule=new RewardRepository.Rule(base.version(),base.title(),base.budgetId(),maximum);
            ResourceFeedbackLimits.Snapshot ceilingSnapshot=null;
            if(cancelled)budgets.releaseOriginal(intent,contributor,rule,maximum);
            else{
                long now=System.currentTimeMillis();if(!"ACTIVE".equals(resource.get("state"))||r.getAcceptedAt()<PlatformStore.number(resource,"starts_at")||r.getAcceptedAt()>=PlatformStore.number(resource,"ends_at")||now-r.getAcceptedAt()>120000||r.getAcceptedAt()>now+30000)throw AssetCommands.invalid("资源已暂停或新请求授权时窗已结束");
                if(maximum.signum()>0){ceilingSnapshot=limits.reserve(ceilings,maximum,r.getAcceptedAt());if(ceilingSnapshot==null)return false;}
                if(!budgets.hold(intent,contributor,rule,maximum))return false;
            }
            store.jdbc.update("INSERT INTO resource_feedback_intent (invocation_id,user_id,resource_id,physical_id,contributor,maximum_tokens,accepted_at,rule_snapshot,rate,maximum_credit,reward_intent,state,confirmed_credit,limit_snapshot) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)",r.getInvocationId(),r.getUserId(),r.getResourceId(),resource.get("physical_id"),contributor,r.getMaximumTokens(),r.getAcceptedAt(),store.encode(rule),rate,maximum,intent,cancelled?"CANCELLED":"HELD",cancelled?BigDecimal.ZERO:null,ceilingSnapshot==null?null:store.encode(ceilingSnapshot));return !cancelled;
        });
    }
    public boolean confirm(String user,String id){
        var holds=store.central(()->store.jdbc.queryForList("SELECT * FROM resource_feedback_intent WHERE user_id=? AND invocation_id=?",user,id));if(holds.isEmpty())return true;var hold=holds.get(0);if(!"HELD".equals(hold.get("state")))return true;
        // Only facts read from the chatbot and account ledgers authorize the rebate.
        var facts=store.user(user,()->store.jdbc.queryForList("SELECT i.state,i.model_snapshot,i.measured_json,a.state AS asset_state FROM ai_invocation i JOIN asset_reservation a ON a.user_id=i.user_id AND a.operation_id=i.invocation_id WHERE i.user_id=? AND i.invocation_id=?",user,id));if(facts.isEmpty())return false;var fact=facts.get(0);
        if(!java.util.Set.of("SETTLED","REJECTED").contains(fact.get("state"))||!"SETTLED".equals(fact.get("asset_state")))return false;
        if("REJECTED".equals(fact.get("state"))){budgets.release((String)hold.get("reward_intent"));done(id,null,BigDecimal.ZERO);return true;}
        var model=store.decode((String)fact.get("model_snapshot"),Map.class);if(!"deepseek".equals(model.get("provider"))||!("resource:"+hold.get("resource_id")).equals(model.get("secretRef")))throw AssetCommands.invalid("回馈资源与原模型快照不匹配");
        var cost=store.central(()->store.jdbc.queryForList("SELECT state,actual_cost FROM supplier_reservation WHERE invocation_id=?",id));if(cost.isEmpty()||!"SETTLED".equals(cost.get(0).get("state"))||cost.get(0).get("actual_cost")==null)return false;
        var usage=store.decode((String)fact.get("measured_json"),Map.class);if(usage==null)return false;long tokens=((Number)usage.get("inputTokens")).longValue()+((Number)usage.get("outputTokens")).longValue();if(tokens<0||tokens>PlatformStore.number(hold,"maximum_tokens"))throw AssetCommands.invalid("回馈确认用量超过原上界");
        BigDecimal maximum=(BigDecimal)hold.get("maximum_credit"),amount=maximum.signum()==0?BigDecimal.ZERO:((BigDecimal)hold.get("rate")).multiply(BigDecimal.valueOf(tokens)).divide(new BigDecimal("1000000"),6,RoundingMode.FLOOR);
        if(amount.signum()==0){budgets.release((String)hold.get("reward_intent"));done(id,null,BigDecimal.ZERO);return true;}
        var base=store.decode((String)hold.get("rule_snapshot"),RewardRepository.Rule.class);var rule=new RewardRepository.Rule(base.version(),base.title(),base.budgetId(),amount);
        var claim=rewards.acceptReserved((String)hold.get("reward_intent"),(String)hold.get("contributor"),"resource_feedback",id,"lifetime",id,rule);done(id,claim.getClaimId(),amount);return true;
    }
    private void done(String id,String claim,BigDecimal amount){store.central(()->store.jdbc.update("UPDATE resource_feedback_intent SET state='CLAIMED',claim_id=?,confirmed_credit=? WHERE invocation_id=? AND state='HELD'",claim,amount,id));}
    public int recover(int limit){int count=0;for(var row:store.central(()->store.jdbc.queryForList("SELECT f.user_id,f.invocation_id FROM resource_feedback_intent f WHERE state='HELD' AND "+com.dyx.market.infrastructure.workflow.WorkflowRetry.filter("FEEDBACK","f.invocation_id")+" ORDER BY accepted_at LIMIT ?",limit))){if(store.recoverOne("FEEDBACK",(String)row.get("invocation_id"),()->{if(!confirm((String)row.get("user_id"),(String)row.get("invocation_id")))throw new IllegalStateException("Invocation facts await confirmation");}))count++;}return count;}
}
