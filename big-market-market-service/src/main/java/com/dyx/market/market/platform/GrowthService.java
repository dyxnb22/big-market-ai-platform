package com.dyx.market.market.platform;

import com.dyx.market.market.reward.RewardRepository;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.Map;

@Service
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
public class GrowthService {
    public record Source(String channelId,String campaignId,int version){}
    private final PlatformStore store;private final OwnerRewardService rewards;private final BudgetIntents budgets;
    public GrowthService(PlatformStore store,OwnerRewardService rewards,BudgetIntents budgets){this.store=store;this.rewards=rewards;this.budgets=budgets;}
    public Object bind(String user,Source source){
        AssetCommands.identifier(source.channelId(),64);AssetCommands.identifier(source.campaignId(),64);
        return store.centralTransaction(()->{
            lockIdentity();
            var old=store.jdbc.queryForList("SELECT * FROM user_attribution WHERE user_id=?",user);if(!old.isEmpty())return old.get(0);
            long now=System.currentTimeMillis();var rule=store.jdbc.queryForList("SELECT * FROM growth_channel WHERE channel_id=? AND campaign_id=? AND version=? AND state='ACTIVE' AND starts_at<=? AND ends_at>?",source.channelId(),source.campaignId(),source.version(),now,now);
            if(rule.isEmpty())throw AssetCommands.invalid("来源规则已过期或未发布");
            var registered=store.jdbc.queryForList("SELECT registered_at FROM auth_registration_fact WHERE user_id=?",user);
            Long registeredAt=registered.isEmpty()?null:PlatformStore.number(registered.get(0),"registered_at");
            if(registeredAt!=null&&now-registeredAt>7L*86400000L)throw AssetCommands.invalid("首次归因绑定期限为注册后七天");
            store.jdbc.update("INSERT INTO user_attribution (user_id,channel_id,campaign_id,rule_version,bound_at,registered_at) VALUES (?,?,?,?,?,?)",user,source.channelId(),source.campaignId(),source.version(),now,registeredAt);
            return store.jdbc.queryForMap("SELECT * FROM user_attribution WHERE user_id=?",user);
        });
    }
    public Object attribution(String user){return store.central(()->{
        var rows=store.jdbc.queryForList("SELECT * FROM user_attribution WHERE user_id=?",user);return rows.isEmpty()?null:rows.get(0);
    });}
    public Object redeem(String user,String code){
        store.text(code,128);String digest=PlatformStore.hash(code.strip());
        Map<String,Object> accepted=store.centralTransaction(()->{
            var codeRows=store.jdbc.queryForList("SELECT campaign_id FROM growth_campaign_code WHERE code_digest=?",digest);
            if(codeRows.isEmpty())throw AssetCommands.invalid("活动码不存在");String campaign=(String)codeRows.get(0).get("campaign_id");
            var campaigns=store.jdbc.queryForList("SELECT * FROM growth_campaign WHERE campaign_id=? FOR UPDATE",campaign);if(campaigns.isEmpty())throw AssetCommands.invalid("活动未发布");var cfg=campaigns.get(0);
            var previous=store.jdbc.queryForList("SELECT * FROM campaign_redemption WHERE user_id=? AND campaign_id=? FOR UPDATE",user,campaign);if(!previous.isEmpty())return previous.get(0);
            var key=store.jdbc.queryForMap("SELECT * FROM growth_campaign_code WHERE code_digest=? FOR UPDATE",digest);
            long now=System.currentTimeMillis();
            if(!"ACTIVE".equals(cfg.get("state"))||!"ACTIVE".equals(key.get("state"))||now<PlatformStore.number(cfg,"starts_at")||now>=PlatformStore.number(cfg,"ends_at")||PlatformStore.number(cfg,"accepted_count")>=PlatformStore.number(cfg,"maximum_redemptions"))throw AssetCommands.invalid("活动已暂停、过期或名额已满");
            if("ONCE".equals(key.get("mode"))&&key.get("bound_user")!=null&&!user.equals(key.get("bound_user")))throw AssetCommands.invalid("一次性码已被其他用户使用");
            var snapshot=rewards.rule("campaign_code");String intent=codeIntent(user,campaign);
            if(!budgets.hold(intent,user,snapshot,snapshot.amount()))throw AssetCommands.invalid("活动奖励预算不足");
            store.jdbc.update("UPDATE growth_campaign SET accepted_count=accepted_count+1 WHERE campaign_id=?",campaign);
            if("ONCE".equals(key.get("mode")))store.jdbc.update("UPDATE growth_campaign_code SET bound_user=? WHERE code_digest=?",user,digest);
            store.jdbc.update("INSERT INTO campaign_redemption (user_id,campaign_id,code_digest,rule_snapshot,accepted_at) VALUES (?,?,?,?,?)",user,campaign,digest,store.encode(snapshot),now);
            return store.jdbc.queryForMap("SELECT * FROM campaign_redemption WHERE user_id=? AND campaign_id=?",user,campaign);
        });
        return fulfillCode(accepted);
    }
    private Object fulfillCode(Map<String,Object> accepted){
        String user=(String)accepted.get("user_id"),campaign=(String)accepted.get("campaign_id");var rule=store.decode((String)accepted.get("rule_snapshot"),RewardRepository.Rule.class);
        var claim=rewards.acceptReserved(codeIntent(user,campaign),user,"campaign_code",campaign,"lifetime",codeIntent(user,campaign),rule);
        store.central(()->store.jdbc.update("UPDATE campaign_redemption SET claim_id=? WHERE user_id=? AND campaign_id=?",claim.getClaimId(),user,campaign));return claim;
    }
    public Object codes(String user){return store.central(()->store.jdbc.queryForList("SELECT campaign_id,accepted_at,claim_id FROM campaign_redemption WHERE user_id=? ORDER BY accepted_at DESC LIMIT 50",user));}
    public Object bindInvitation(String user,String inviter){
        AssetCommands.identifier(inviter,32);if(user.equals(inviter))throw AssetCommands.invalid("不能邀请自己");
        return store.centralTransaction(()->{
            lockIdentity();var old=store.jdbc.queryForList("SELECT * FROM user_invitation WHERE invitee=?",user);
            if(!old.isEmpty()){if(!inviter.equals(old.get(0).get("inviter")))throw AssetCommands.invalid("首次邀请关系不能替换");return old.get(0);}
            var registration=store.jdbc.queryForList("SELECT registered_at FROM auth_registration_fact WHERE user_id=?",user);
            long now=System.currentTimeMillis();if(registration.isEmpty()||now-PlatformStore.number(registration.get(0),"registered_at")>7L*86400000)throw AssetCommands.invalid("邀请须在真实注册后七天内首次绑定");
            if(store.jdbc.queryForList("SELECT user_id FROM auth_user WHERE user_id=? AND status='active'",inviter).isEmpty())throw AssetCommands.invalid("邀请人账号无效");
            if(!store.jdbc.queryForList("SELECT contribution_id FROM user_contribution WHERE user_id=? AND state='ACCEPTED' LIMIT 1",user).isEmpty())throw AssetCommands.invalid("贡献采纳后不能补绑邀请");
            store.jdbc.update("INSERT INTO user_invitation (invitee,inviter,bound_at,qualifying_until,state,contributor_rule,inviter_rule) VALUES (?,?,?,?,'PENDING',?,?)",user,inviter,now,now+30L*86400000,store.encode(rewards.rule("invite_contributor")),store.encode(rewards.rule("invite_inviter")));
            return store.jdbc.queryForMap("SELECT * FROM user_invitation WHERE invitee=?",user);
        });
    }
    /** Called inside the contribution acceptance transaction, before the accepted fact is written. */
    public void qualifyInvitation(String user,String contribution,String reviewer){
        var rows=store.jdbc.queryForList("SELECT * FROM user_invitation WHERE invitee=? FOR UPDATE",user);if(rows.isEmpty())return;var relation=rows.get(0);
        if(!"PENDING".equals(relation.get("state")))return;
        String inviter=(String)relation.get("inviter");
        if(System.currentTimeMillis()>PlatformStore.number(relation,"qualifying_until")) {store.jdbc.update("UPDATE user_invitation SET state='EXPIRED' WHERE invitee=?",user);return;}
        // Inviter reviewing their invitee cannot create an independent qualifying fact.
        if(inviter.equals(reviewer))return;
        var contributor=store.decode((String)relation.get("contributor_rule"),RewardRepository.Rule.class);var sponsor=store.decode((String)relation.get("inviter_rule"),RewardRepository.Rule.class);
        if(!budgets.hold(inviteIntent(user,false),user,contributor,contributor.amount())||!budgets.hold(inviteIntent(user,true),inviter,sponsor,sponsor.amount()))throw AssetCommands.invalid("邀请奖励预算不足，采纳尚未接受");
        store.jdbc.update("UPDATE user_invitation SET state='QUALIFIED',accepted_contribution=? WHERE invitee=? AND state='PENDING'",contribution,user);
    }
    public Object invitations(String user){return store.central(()->store.jdbc.queryForList("SELECT invitee,inviter,bound_at,qualifying_until,accepted_contribution,IF(state='PENDING' AND qualifying_until<?,'EXPIRED',state) AS state FROM user_invitation WHERE invitee=? OR inviter=? ORDER BY bound_at DESC LIMIT 50",System.currentTimeMillis(),user,user));}
    public int recover(int limit){
        int count=0;for(var row:store.central(()->store.jdbc.queryForList("SELECT r.* FROM campaign_redemption r JOIN platform_reward_intent b ON b.intent_id=CONCAT('code_',LEFT(SHA2(CONCAT(r.user_id,':',r.campaign_id),256),48)) WHERE r.claim_id IS NULL AND "+com.dyx.market.infrastructure.workflow.WorkflowRetry.filter("CODE","b.intent_id")+" ORDER BY r.accepted_at LIMIT ?",limit))){if(store.recoverOne("CODE",codeIntent((String)row.get("user_id"),(String)row.get("campaign_id")),()->fulfillCode(row)))count++;}
        for(var row:store.central(()->store.jdbc.queryForList("SELECT i.* FROM user_invitation i WHERE state='QUALIFIED' AND "+com.dyx.market.infrastructure.workflow.WorkflowRetry.filter("INVITE","i.invitee")+" ORDER BY bound_at LIMIT ?",limit))){if(store.recoverOne("INVITE",(String)row.get("invitee"),()->{
            String user=(String)row.get("invitee"),inviter=(String)row.get("inviter"),source=(String)row.get("accepted_contribution");
            rewards.acceptReserved(inviteIntent(user,false),user,"invite_contributor","global","lifetime",source,store.decode((String)row.get("contributor_rule"),RewardRepository.Rule.class));
            rewards.acceptReserved(inviteIntent(user,true),inviter,"invite_inviter",user,"lifetime",source,store.decode((String)row.get("inviter_rule"),RewardRepository.Rule.class));
            store.central(()->store.jdbc.update("UPDATE user_invitation SET state='CLAIMED' WHERE invitee=? AND state='QUALIFIED'",user));
        }))count++;}
        return count;
    }
    private void lockIdentity(){store.jdbc.queryForList("SELECT id FROM auth_identity_lock WHERE id=1 FOR UPDATE");}
    private static String codeIntent(String user,String campaign){return "code_"+PlatformStore.hash(user+":"+campaign).substring(0,48);}
    private static String inviteIntent(String user,boolean inviter){return (inviter?"inviter_":"invitee_")+user;}
}
