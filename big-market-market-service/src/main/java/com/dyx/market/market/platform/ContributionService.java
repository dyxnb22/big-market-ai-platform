package com.dyx.market.market.platform;

import com.dyx.market.market.reward.RewardRepository;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
public class ContributionService {
    public record Evidence(String goal,String steps,String sample,String result,String artifactUrl){}
    public record Submission(String requestId,String title,Evidence evidence,boolean publicConsent,String themeId,Integer themeVersion){}
    public record Review(int expectedVersion,String decision,String evidence){}
    public record ReuseSubmission(String requestId,String steps,String result,String artifactUrl){}
    private final PlatformStore store;private final OwnerRewardService rewards;private final BudgetIntents budgets;private final GrowthService growth;
    public ContributionService(PlatformStore store,OwnerRewardService rewards,BudgetIntents budgets,GrowthService growth){this.store=store;this.rewards=rewards;this.budgets=budgets;this.growth=growth;}
    public Object submit(String user,Submission request){
        if(request==null||request.evidence()==null)throw AssetCommands.invalid("成果证据不能为空");
        AssetCommands.identifier(request.requestId(),64);store.text(request.title(),128);var evidence=request.evidence();
        store.text(evidence.goal(),2000);store.text(evidence.steps(),8000);store.text(evidence.sample(),8000);store.text(evidence.result(),8000);store.text(evidence.artifactUrl(),1000);
        try{var url=java.net.URI.create(evidence.artifactUrl());if(!"https".equals(url.getScheme())||url.getHost()==null||url.getUserInfo()!=null)throw new IllegalArgumentException();}catch(RuntimeException e){throw AssetCommands.invalid("成果链接须为不含凭证的 HTTPS 链接");}
        String hash=PlatformStore.hash(store.encode(request)),artifact=PlatformStore.hash(evidence.artifactUrl().strip()+"\n"+evidence.result().strip());
        return store.centralTransaction(()->{
            var old=store.jdbc.queryForList("SELECT * FROM user_contribution WHERE user_id=? AND request_id=?",user,request.requestId());
            if(!old.isEmpty()){if(!hash.equals(old.get(0).get("input_hash")))throw AssetCommands.invalid("同一提交编号的内容不能改变");return sanitize(old.get(0));}
            if(request.themeId()!=null){AssetCommands.identifier(request.themeId(),64);long now=System.currentTimeMillis();
                if(store.jdbc.queryForList("SELECT theme_id FROM contribution_theme WHERE theme_id=? AND version=? AND state='ACTIVE' AND starts_at<=? AND ends_at>?",request.themeId(),request.themeVersion(),now,now).isEmpty())throw AssetCommands.invalid("主题活动未开放");}
            String id="co_"+UUID.randomUUID().toString().replace("-","");
            try{store.jdbc.update("INSERT INTO user_contribution (contribution_id,user_id,request_id,input_hash,artifact_hash,title,evidence,public_consent,theme_id,theme_version,state,version,submitted_at) VALUES (?,?,?,?,?,?,?,?,?,?,'PENDING',1,?)",id,user,request.requestId(),hash,artifact,request.title(),store.encode(evidence),request.publicConsent(),request.themeId(),request.themeVersion(),System.currentTimeMillis());}
            catch(DuplicateKeyException e){var winner=store.jdbc.queryForList("SELECT * FROM user_contribution WHERE user_id=? AND request_id=?",user,request.requestId());if(winner.isEmpty()||!hash.equals(winner.get(0).get("input_hash")))throw AssetCommands.invalid("此成果已提交，不能复制取得另一份资格");return sanitize(winner.get(0));}
            store.audit(user,"CONTRIBUTION",id,"SUBMIT",1,"Submitted immutable evidence");return sanitize(required(id,false));
        });
    }
    public Object review(String actor,String id,Review request){
        AssetCommands.identifier(id,64);if(request==null||!List.of("ACCEPTED","REJECTED").contains(request.decision()))throw AssetCommands.invalid("审核结论非法");store.text(request.evidence(),2000);
        var accepted=store.centralTransaction(()->{
            var current=required(id,true);String user=(String)current.get("user_id");if(actor.equals(user))throw AssetCommands.invalid("审核者不能审核自己的成果");
            int version=(int)PlatformStore.number(current,"version");
            if(request.decision().equals(current.get("state"))&&actor.equals(current.get("reviewer"))&&request.evidence().equals(current.get("review_evidence"))&&version==request.expectedVersion()+1)return current;
            if(version!=request.expectedVersion()||!"PENDING".equals(current.get("state")))throw AssetCommands.invalid("审核版本已变化，请读取原成果");
            String intent=null,ruleJson=null;long now=System.currentTimeMillis();
            if("ACCEPTED".equals(request.decision())){
                String month=DateTimeFormatter.ofPattern("yyyyMM").format(Instant.ofEpochMilli(now).atZone(ZoneId.of("Asia/Shanghai")));
                store.jdbc.update("INSERT IGNORE INTO contribution_month_limit (user_id,month_key) VALUES (?,?)",user,month);
                if(store.jdbc.update("UPDATE contribution_month_limit SET accepted_count=accepted_count+1 WHERE user_id=? AND month_key=? AND accepted_count<3",user,month)!=1)throw AssetCommands.invalid("每人每月最多接受三份奖励成果");
                if(current.get("theme_id")!=null&&store.jdbc.update("UPDATE contribution_theme SET accepted_count=accepted_count+1 WHERE theme_id=? AND version=? AND state='ACTIVE' AND accepted_count<maximum_accepted AND ends_at>?",current.get("theme_id"),current.get("theme_version"),now)!=1)throw AssetCommands.invalid("主题名额已满或审核时窗已结束");
                var rule=rewards.rule("contribution");intent="contrib_"+id;ruleJson=store.encode(rule);
                if(!budgets.hold(intent,user,rule,rule.amount()))throw AssetCommands.invalid("贡献奖励预算不足，尚未采纳");
                growth.qualifyInvitation(user,id,actor);
                store.jdbc.update("INSERT INTO user_reputation (user_id,accepted_count) VALUES (?,1) ON DUPLICATE KEY UPDATE accepted_count=accepted_count+1",user);
            }
            store.jdbc.update("UPDATE user_contribution SET state=?,version=version+1,reviewer=?,review_evidence=?,reviewed_at=?,rule_snapshot=?,reward_intent=?,reputation_applied=? WHERE contribution_id=? AND version=? AND state='PENDING'",request.decision(),actor,request.evidence(),now,ruleJson,intent,"ACCEPTED".equals(request.decision()),id,request.expectedVersion());
            store.audit(actor,"CONTRIBUTION",id,request.decision(),version+1,request.evidence());return required(id,false);
        });
        if("ACCEPTED".equals(accepted.get("state")))fulfill(accepted);
        return store.central(()->sanitize(required(id,false)));
    }
    private void fulfill(Map<String,Object> fact){
        var rule=store.decode((String)fact.get("rule_snapshot"),RewardRepository.Rule.class);String id=(String)fact.get("contribution_id"),user=(String)fact.get("user_id");
        var claim=rewards.acceptReserved((String)fact.get("reward_intent"),user,"contribution",id,"lifetime",id,rule);
        store.central(()->store.jdbc.update("UPDATE user_contribution SET reward_claim=? WHERE contribution_id=? AND state='ACCEPTED'",claim.getClaimId(),id));
    }
    public int recover(int limit){int count=0;for(var row:store.central(()->store.jdbc.queryForList("SELECT c.* FROM user_contribution c WHERE state='ACCEPTED' AND reward_claim IS NULL AND "+com.dyx.market.infrastructure.workflow.WorkflowRetry.filter("CONTRIBUTION","c.contribution_id")+" ORDER BY reviewed_at LIMIT ?",limit))){if(store.recoverOne("CONTRIBUTION",(String)row.get("contribution_id"),()->fulfill(row)))count++;}return count;}
    public Object mine(String user){return store.central(()->{
        var facts=store.jdbc.queryForList("SELECT * FROM user_contribution WHERE user_id=? ORDER BY submitted_at DESC LIMIT 50",user).stream().map(this::sanitize).toList();
        var scores=store.jdbc.queryForList("SELECT accepted_count FROM user_reputation WHERE user_id=?",user);
        return Map.of("submissions",facts,"reputation",scores.isEmpty()?0:scores.get(0).get("accepted_count"),"monthlyMaximum",3);
    });}
    public Object pending(){return store.central(()->store.jdbc.queryForList("SELECT * FROM user_contribution WHERE state='PENDING' ORDER BY submitted_at LIMIT 50").stream().map(this::sanitize).toList());}
    public Object showcase(){return store.central(()->store.jdbc.queryForList("SELECT c.contribution_id,c.title,c.evidence,c.theme_id,c.reviewed_at,(SELECT COUNT(*) FROM contribution_reuse r WHERE r.contribution_id=c.contribution_id AND r.state='VERIFIED') AS verified_reusers FROM user_contribution c WHERE c.state='ACCEPTED' AND c.public_consent=true ORDER BY c.reviewed_at DESC LIMIT 50"));}
    public Object submitReuse(String user,String id,ReuseSubmission r){
        AssetCommands.identifier(id,64);if(r==null)throw AssetCommands.invalid("复用证据不能为空");AssetCommands.identifier(r.requestId(),64);store.text(r.steps(),8000);store.text(r.result(),8000);store.text(r.artifactUrl(),1000);
        try{var url=java.net.URI.create(r.artifactUrl());if(!"https".equals(url.getScheme())||url.getHost()==null||url.getUserInfo()!=null)throw new IllegalArgumentException();}catch(RuntimeException e){throw AssetCommands.invalid("复用成果须有不含凭证的 HTTPS 链接");}
        String hash=PlatformStore.hash(id+"\n"+store.encode(r));return store.centralTransaction(()->{
            var old=store.jdbc.queryForList("SELECT * FROM contribution_reuse WHERE user_id=? AND request_id=?",user,r.requestId());
            if(!old.isEmpty()){if(!hash.equals(old.get(0).get("input_hash")))throw AssetCommands.invalid("原复用证据不能替换");return sanitize(old.get(0));}
            var original=required(id,true);if(!"ACCEPTED".equals(original.get("state"))||!Boolean.TRUE.equals(original.get("public_consent")))throw AssetCommands.invalid("仅已采纳且本人公开的成果允许提交复用证据");if(user.equals(original.get("user_id")))throw AssetCommands.invalid("自己的原成果不计为独立复用");
            String reuse="reuse_"+UUID.randomUUID().toString().replace("-","");
            try{store.jdbc.update("INSERT INTO contribution_reuse (reuse_id,contribution_id,user_id,request_id,input_hash,evidence,submitted_at) VALUES (?,?,?,?,?,?,?)",reuse,id,user,r.requestId(),hash,store.encode(r),System.currentTimeMillis());}
            catch(DuplicateKeyException e){var winner=store.jdbc.queryForList("SELECT * FROM contribution_reuse WHERE user_id=? AND request_id=?",user,r.requestId());if(winner.isEmpty()||!hash.equals(winner.get(0).get("input_hash")))throw AssetCommands.invalid("此案例已有你的复用记录，请查询原记录");return sanitize(winner.get(0));}
            store.audit(user,"CONTRIBUTION_REUSE",reuse,"SUBMIT",1,"Independent reuse evidence");return sanitize(store.jdbc.queryForMap("SELECT * FROM contribution_reuse WHERE reuse_id=?",reuse));
        });
    }
    public Object myReuse(String user){return store.central(()->store.jdbc.queryForList("SELECT * FROM contribution_reuse WHERE user_id=? ORDER BY submitted_at DESC LIMIT 50",user).stream().map(this::sanitize).toList());}
    public Object pendingReuse(){return store.central(()->store.jdbc.queryForList("SELECT * FROM contribution_reuse WHERE state='PENDING' ORDER BY submitted_at LIMIT 50").stream().map(this::sanitize).toList());}
    public Object reviewReuse(String actor,String id,Review r){
        AssetCommands.identifier(id,64);if(r==null||!List.of("ACCEPTED","REJECTED").contains(r.decision()))throw AssetCommands.invalid("复用审核结论非法");store.text(r.evidence(),2000);String next="ACCEPTED".equals(r.decision())?"VERIFIED":"REJECTED";
        return store.centralTransaction(()->{var rows=store.jdbc.queryForList("SELECT * FROM contribution_reuse WHERE reuse_id=? FOR UPDATE",id);if(rows.isEmpty())throw AssetCommands.invalid("复用记录不存在");var current=rows.get(0);var original=required((String)current.get("contribution_id"),false);
            if(actor.equals(current.get("user_id"))||actor.equals(original.get("user_id")))throw AssetCommands.invalid("复用者和原成果作者不能审核这份复用记录");int version=(int)PlatformStore.number(current,"version");
            if(next.equals(current.get("state"))&&actor.equals(current.get("reviewer"))&&r.evidence().equals(current.get("review_evidence"))&&version==r.expectedVersion()+1)return sanitize(current);
            if(!"PENDING".equals(current.get("state"))||version!=r.expectedVersion())throw AssetCommands.invalid("复用审核版本已变化");
            store.jdbc.update("UPDATE contribution_reuse SET state=?,version=version+1,reviewer=?,review_evidence=?,reviewed_at=? WHERE reuse_id=? AND version=? AND state='PENDING'",next,actor,r.evidence(),System.currentTimeMillis(),id,r.expectedVersion());store.audit(actor,"CONTRIBUTION_REUSE",id,next,version+1,r.evidence());return sanitize(store.jdbc.queryForMap("SELECT * FROM contribution_reuse WHERE reuse_id=?",id));
        });
    }
    public Object themes(){long now=System.currentTimeMillis();return store.central(()->store.jdbc.queryForList("SELECT theme_id,version,title,requirements,starts_at,ends_at,maximum_accepted,accepted_count FROM contribution_theme WHERE state='ACTIVE' AND starts_at<=? AND ends_at>? ORDER BY starts_at DESC LIMIT 20",now,now));}
    public void consent(String user,String id,boolean consent){store.centralTransaction(()->{if(store.jdbc.update("UPDATE user_contribution SET public_consent=? WHERE user_id=? AND contribution_id=?",consent,user,id)!=1)throw AssetCommands.invalid("成果不存在或不属于当前用户");store.audit(user,"CONTRIBUTION",id,consent?"PUBLISH":"HIDE",0,"Owner changed publication consent");return null;});}
    private Map<String,Object> required(String id,boolean lock){var rows=store.jdbc.queryForList("SELECT * FROM user_contribution WHERE contribution_id=?"+(lock?" FOR UPDATE":""),id);if(rows.isEmpty())throw AssetCommands.invalid("成果不存在");return rows.get(0);}
    private Map<String,Object> sanitize(Map<String,Object> value){var safe=new java.util.LinkedHashMap<>(value);safe.remove("input_hash");safe.remove("artifact_hash");safe.remove("rule_snapshot");safe.remove("reward_intent");return safe;}
}
