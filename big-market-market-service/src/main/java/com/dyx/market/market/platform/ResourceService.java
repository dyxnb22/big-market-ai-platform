package com.dyx.market.market.platform;
import com.dyx.market.trigger.api.support.AssetCommands;
import com.dyx.market.types.security.ResourceSecretCodec;
import com.dyx.market.types.security.SupplierResourceIdentity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
@Service
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
public class ResourceService {
    public record Submit(String requestId,String label,String physicalId,String baseUrl,String secret,String authorization){}
    public record Review(int expectedVersion,String decision,String evidence,String currency,int maximumSlots,BigDecimal costBudget,long startsAt,long endsAt,BigDecimal feedbackPerMillion){}
    private final PlatformStore store;private final OwnerRewardService rewards;private final ResourceFeedbackLimits limits;
    @Value("${platform.resources.master-key:}")private String masterKey;
    public ResourceService(PlatformStore store,OwnerRewardService rewards,ResourceFeedbackLimits limits){this.store=store;this.rewards=rewards;this.limits=limits;}
    public Object submit(String user,Submit request){
        if(request==null)throw AssetCommands.invalid("资源提交不能为空");AssetCommands.identifier(request.requestId(),64);store.text(request.label(),128);store.text(request.secret(),4096);store.text(request.authorization(),4000);
        if(!"https://api.deepseek.com".equals(request.baseUrl()))throw AssetCommands.invalid("当前资源适配器仅接 DeepSeek 官方 HTTPS API");
        String fingerprint=SupplierResourceIdentity.fingerprint(request.baseUrl(),request.secret()),hash=PlatformStore.hash(store.encode(List.of(request.requestId(),request.label(),fingerprint,request.authorization())));
        return store.centralTransaction(()->{
            var prior=store.jdbc.queryForList("SELECT resource_id,input_hash FROM contributed_resource WHERE user_id=? AND request_id=?",user,request.requestId());if(!prior.isEmpty()){if(!hash.equals(prior.get(0).get("input_hash")))throw AssetCommands.invalid("原资源提交不能替换");return safe((String)prior.get(0).get("resource_id"));}
            if(!store.jdbc.queryForList("SELECT resource_id FROM supplier_physical_identity WHERE canonical_fingerprint IS NULL LIMIT 1").isEmpty())throw AssetCommands.invalid("旧物理资源身份须先沿原目录归一，再接受新资源提交");
            String physical="physical_"+fingerprint.substring(0,48);store.jdbc.update("INSERT IGNORE INTO supplier_physical_identity (credential_fingerprint,canonical_fingerprint,resource_id) VALUES (?,?,?)",fingerprint,fingerprint,physical);
            physical=store.jdbc.queryForObject("SELECT resource_id FROM supplier_physical_identity WHERE canonical_fingerprint=? OR credential_fingerprint=? LIMIT 1",String.class,fingerprint,fingerprint);
            String id="rs_"+UUID.randomUUID().toString().replace("-","");String encrypted=new ResourceSecretCodec(masterKey).encrypt(request.secret(),id);
            store.jdbc.update("INSERT INTO contributed_resource (resource_id,user_id,request_id,input_hash,physical_id,label,base_url,encrypted_secret,authorization_evidence,state,version,submitted_at) VALUES (?,?,?,?,?,?,?,?,?,'PENDING',1,?)",id,user,request.requestId(),hash,physical,request.label(),request.baseUrl(),encrypted,request.authorization(),System.currentTimeMillis());
            store.audit(user,"RESOURCE",id,"SUBMIT",1,"Authorization evidence submitted; credentials encrypted");return safe(id);
        });
    }
    public Object review(String actor,String id,Review r){
        if(r==null||!List.of("ACTIVE","REJECTED").contains(r.decision()))throw AssetCommands.invalid("资源审核结论非法");store.text(r.evidence(),2000);
        return store.centralTransaction(()->{
            var rows=store.jdbc.queryForList("SELECT * FROM contributed_resource WHERE resource_id=? FOR UPDATE",id);if(rows.isEmpty())throw AssetCommands.invalid("资源不存在");var current=rows.get(0);
            if(actor.equals(current.get("user_id")))throw AssetCommands.invalid("资源不能自审");if(r.expectedVersion()!=PlatformStore.number(current,"version")||!"PENDING".equals(current.get("state")))throw AssetCommands.invalid("资源审核版本已变化");
            String rule=null;
            if("ACTIVE".equals(r.decision())){
                if(r.currency()==null||!r.currency().matches("[A-Z]{3,8}")||r.maximumSlots()<1||r.maximumSlots()>32||r.endsAt()<=r.startsAt()||r.endsAt()-r.startsAt()>90L*86400000||r.endsAt()<=System.currentTimeMillis())throw AssetCommands.invalid("资源须有明确币种、并发和不超过90天的授权窗口");
                AssetCommands.amount(r.costBudget());AssetCommands.amount(r.feedbackPerMillion());if(r.feedbackPerMillion().signum()>0)limits.requirePublished((String)current.get("physical_id"),(String)current.get("user_id"));rule=store.encode(rewards.rule("resource_feedback"));
                new ResourceSecretCodec(masterKey).decrypt((String)current.get("encrypted_secret"),id);
                store.jdbc.update("INSERT IGNORE INTO supplier_capacity (resource_id,currency,state,maximum_slots,cost_budget) VALUES (?,?,'ACTIVE',?,?)",current.get("physical_id"),r.currency(),r.maximumSlots(),r.costBudget());
                // A second logical contribution cannot raise the existing physical ceiling.
                var capacity=store.jdbc.queryForMap("SELECT * FROM supplier_capacity WHERE resource_id=? FOR UPDATE",current.get("physical_id"));
                if(!r.currency().equals(capacity.get("currency"))||r.maximumSlots()>PlatformStore.number(capacity,"maximum_slots")||r.costBudget().compareTo((BigDecimal)capacity.get("cost_budget"))>0)throw AssetCommands.invalid("同一物理资源须沿用已有容量及成本上限");
            }
            store.jdbc.update("UPDATE contributed_resource SET state=?,version=version+1,reviewer=?,review_evidence=?,starts_at=?,ends_at=?,feedback_rule=?,feedback_rate=? WHERE resource_id=? AND state='PENDING' AND version=?",r.decision(),actor,r.evidence(),r.startsAt(),r.endsAt(),rule,r.feedbackPerMillion(),id,r.expectedVersion());
            store.audit(actor,"RESOURCE",id,r.decision(),r.expectedVersion()+1,r.evidence());return safe(id);
        });
    }
    public void pause(String actor,String id,String evidence){store.text(evidence,2000);store.centralTransaction(()->{
        var rows=store.jdbc.queryForList("SELECT user_id,physical_id FROM contributed_resource WHERE resource_id=? FOR UPDATE",id);if(rows.isEmpty())throw AssetCommands.invalid("资源不存在");
        store.jdbc.update("UPDATE contributed_resource SET state='PAUSED',version=version+1 WHERE resource_id=? AND state='ACTIVE'",id);store.jdbc.update("UPDATE supplier_capacity SET state='PAUSED' WHERE resource_id=?",rows.get(0).get("physical_id"));store.audit(actor,"RESOURCE",id,"PAUSE",0,evidence);return null;
    });}
    public Object mine(String user){return store.central(()->store.jdbc.queryForList("SELECT resource_id FROM contributed_resource WHERE user_id=? ORDER BY submitted_at DESC LIMIT 50",user).stream().map(row->safe((String)row.get("resource_id"))).toList());}
    public Object pending(){return store.central(()->store.jdbc.queryForList("SELECT resource_id FROM contributed_resource WHERE state='PENDING' ORDER BY submitted_at LIMIT 50").stream().map(row->safe((String)row.get("resource_id"))).toList());}
    private Map<String,Object> safe(String id){return store.jdbc.queryForMap("SELECT resource_id,user_id,physical_id,label,base_url,authorization_evidence,state,version,submitted_at,reviewer,review_evidence,starts_at,ends_at,feedback_rate FROM contributed_resource WHERE resource_id=?",id);}
}
