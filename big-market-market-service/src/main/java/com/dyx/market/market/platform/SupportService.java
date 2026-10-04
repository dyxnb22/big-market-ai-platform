package com.dyx.market.market.platform;
import com.dyx.market.trigger.api.dto.EntitlementGrantDTO;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
@Service
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
public class SupportService {
    public record Exchange(String requestId,String productId,int version){}
    public record Application(String requestId,String title,String kind,String goal,String evidence,String renewalOf,String completionContribution){}
    public record Review(int expectedVersion,String decision,String evidence,String productId,int productVersion){}
    private final PlatformStore store;private final EntitlementGateway account;
    public SupportService(PlatformStore store,EntitlementGateway account){this.store=store;this.account=account;}
    public Object products(){return store.central(()->store.jdbc.queryForList("SELECT p.*,c.state AS supply_state FROM resource_product p JOIN supplier_capacity c ON c.resource_id=p.physical_id WHERE p.state='ACTIVE' ORDER BY p.product_id,p.version DESC LIMIT 50"));}
    public Object redeem(String user,Exchange r){
        if(r==null)throw AssetCommands.invalid("兑换意图不能为空");AssetCommands.identifier(r.requestId(),64);AssetCommands.identifier(r.productId(),64);
        return store.centralTransaction(()->{
            lockUser(user);var prior=store.jdbc.queryForList("SELECT * FROM resource_exchange WHERE user_id=? AND request_id=?",user,r.requestId());if(!prior.isEmpty()){var original=prior.get(0);if(!r.productId().equals(original.get("product_id"))||r.version()!=PlatformStore.number(original,"product_version"))throw AssetCommands.invalid("原兑换商品版本不能替换");return safeExchange(original);}
            if(store.jdbc.queryForObject("SELECT COUNT(*) FROM resource_exchange WHERE user_id=? AND product_id=? AND kind='PURCHASE' AND state NOT IN ('CANCELLED','REJECTED')",Integer.class,user,r.productId())>=5)throw AssetCommands.invalid("每人同一资源商品最多五个批次");
            return safeExchange(acceptExchange(user,r.requestId(),r.productId(),r.version(),"PURCHASE",r.requestId()));
        });
    }
    private Map<String,Object> acceptExchange(String user,String request,String productId,int version,String kind,String source){
        var rows=store.jdbc.queryForList("SELECT * FROM resource_product WHERE product_id=? AND version=? FOR UPDATE",productId,version);if(rows.isEmpty())throw AssetCommands.invalid("资源商品未发布");var product=rows.get(0);
        var capacity=store.jdbc.queryForList("SELECT state,currency,cost_budget-used_cost-held_cost AS remaining FROM supplier_capacity WHERE resource_id=? FOR UPDATE",product.get("physical_id"));
        if(!"ACTIVE".equals(product.get("state"))||capacity.isEmpty()||!"ACTIVE".equals(capacity.get(0).get("state"))||!product.get("currency").equals(capacity.get(0).get("currency"))||((BigDecimal)product.get("estimated_cost_per_grant")).compareTo((BigDecimal)capacity.get(0).get("remaining"))>0)throw AssetCommands.invalid("供给已暂停或预算不足，不能接受新资源包");
        if(store.jdbc.update("UPDATE resource_product SET held_grants=held_grants+1 WHERE product_id=? AND version=? AND held_grants+granted_count<maximum_grants",productId,version)!=1)throw AssetCommands.invalid("本批商品名额已满");
        long now=System.currentTimeMillis();String id="ex_"+UUID.randomUUID().toString().replace("-","");
        var grant=EntitlementGrantDTO.builder().userId(user).operationId(id).batchId("batch_"+id).model((String)product.get("model_id")).source(id).units((BigDecimal)product.get("allowance_units")).priceCredit("SUPPORT".equals(kind)?BigDecimal.ZERO:(BigDecimal)product.get("price_credit")).notBefore(now).expiresAt(now+PlatformStore.number(product,"duration_days")*86400000L).build();
        store.jdbc.update("INSERT INTO resource_exchange (exchange_id,user_id,request_id,product_id,product_version,kind,source_id,state,grant_request,accepted_at) VALUES (?,?,?,?,?,?,?,'PREPARED',?,?)",id,user,request,productId,version,kind,"PURCHASE".equals(kind)?"purchase_"+PlatformStore.hash(user+":"+source).substring(0,48):source,store.encode(grant),now);
        return store.jdbc.queryForMap("SELECT * FROM resource_exchange WHERE exchange_id=?",id);
    }
    public Object apply(String user,Application r){
        if(r==null||!java.util.Set.of("LEARNING","OPEN_SOURCE").contains(r.kind()))throw AssetCommands.invalid("支持计划仅接受学习或开源项目");AssetCommands.identifier(r.requestId(),64);store.text(r.title(),128);store.text(r.goal(),4000);store.text(r.evidence(),8000);String hash=PlatformStore.hash(store.encode(r));
        return store.centralTransaction(()->{
            lockUser(user);var prior=store.jdbc.queryForList("SELECT * FROM support_application WHERE user_id=? AND request_id=?",user,r.requestId());if(!prior.isEmpty()){if(!hash.equals(prior.get(0).get("input_hash")))throw AssetCommands.invalid("原支持申请不能改写");return prior.get(0);}
            if(store.jdbc.queryForObject("SELECT COUNT(*) FROM support_application WHERE user_id=? AND state='PENDING'",Integer.class,user)>=1)throw AssetCommands.invalid("已有待审核的项目申请");
            if(r.renewalOf()!=null){AssetCommands.identifier(r.renewalOf(),64);AssetCommands.identifier(r.completionContribution(),64);
                if(store.jdbc.queryForList("SELECT a.application_id FROM support_application a JOIN resource_exchange e ON e.exchange_id=a.exchange_id JOIN user_contribution c ON c.contribution_id=? AND c.user_id=a.user_id AND c.state='ACCEPTED' AND c.submitted_at>COALESCE(e.granted_at,e.grant_confirmed_at) WHERE a.application_id=? AND a.user_id=? AND a.state='GRANTED' AND e.state='GRANTED'",r.completionContribution(),r.renewalOf(),user).isEmpty())throw AssetCommands.invalid("续期需要原批次实际到账后提交并获采纳的本人新成果；旧批次以到账确认时间为准");
                if(!store.jdbc.queryForList("SELECT application_id FROM support_application WHERE renewal_of=?",r.renewalOf()).isEmpty())throw AssetCommands.invalid("原支持批次已有续期申请，请查询原申请");
                if(!store.jdbc.queryForList("SELECT application_id FROM support_completion_use WHERE contribution_id=?",r.completionContribution()).isEmpty())throw AssetCommands.invalid("这份完成成果已用于一次支持续期");}
            String id="support_"+UUID.randomUUID().toString().replace("-","");store.jdbc.update("INSERT INTO support_application (application_id,user_id,request_id,input_hash,title,kind,goal,evidence,renewal_of,completion_contribution,state,version,submitted_at) VALUES (?,?,?,?,?,?,?,?,?,?,'PENDING',1,?)",id,user,r.requestId(),hash,r.title(),r.kind(),r.goal(),r.evidence(),r.renewalOf(),r.completionContribution(),System.currentTimeMillis());
            store.audit(user,"SUPPORT",id,"APPLY",1,"Project goal and evidence submitted");return store.jdbc.queryForMap("SELECT * FROM support_application WHERE application_id=?",id);
        });
    }
    public Object review(String actor,String id,Review r){
        if(r==null||!java.util.Set.of("APPROVED","REJECTED").contains(r.decision()))throw AssetCommands.invalid("支持审核结论非法");store.text(r.evidence(),2000);
        return store.centralTransaction(()->{
            var rows=store.jdbc.queryForList("SELECT * FROM support_application WHERE application_id=? FOR UPDATE",id);if(rows.isEmpty())throw AssetCommands.invalid("申请不存在");var application=rows.get(0);
            if(actor.equals(application.get("user_id")))throw AssetCommands.invalid("支持申请不能自审");
            if(PlatformStore.number(application,"version")==r.expectedVersion()+1&&actor.equals(application.get("reviewer"))&&r.evidence().equals(application.get("review_evidence"))){
                if(application.get("exchange_id")!=null&&"APPROVED".equals(r.decision())){var original=store.jdbc.queryForMap("SELECT product_id,product_version FROM resource_exchange WHERE exchange_id=?",application.get("exchange_id"));if(r.productId().equals(original.get("product_id"))&&r.productVersion()==PlatformStore.number(original,"product_version"))return application;}
                else if(application.get("exchange_id")==null&&"REJECTED".equals(r.decision())&&"REJECTED".equals(application.get("state")))return application;
            }
            if(r.expectedVersion()!=PlatformStore.number(application,"version")||!"PENDING".equals(application.get("state")))throw AssetCommands.invalid("支持申请版本已变化");
            String exchange=null;if("APPROVED".equals(r.decision())){
                if(application.get("renewal_of")!=null){String completion=(String)application.get("completion_contribution");store.jdbc.queryForList("SELECT contribution_id FROM user_contribution WHERE contribution_id=? FOR UPDATE",completion);if(!store.jdbc.queryForList("SELECT application_id FROM support_completion_use WHERE contribution_id=?",completion).isEmpty())throw AssetCommands.invalid("这份完成成果已用于一次支持续期");store.jdbc.update("INSERT INTO support_completion_use (contribution_id,application_id,user_id) VALUES (?,?,?)",completion,id,application.get("user_id"));}
                AssetCommands.identifier(r.productId(),64);var result=acceptExchange((String)application.get("user_id"),id,r.productId(),r.productVersion(),"SUPPORT",id);exchange=(String)result.get("exchange_id");
            }
            store.jdbc.update("UPDATE support_application SET state=?,version=version+1,reviewer=?,review_evidence=?,exchange_id=? WHERE application_id=? AND state='PENDING' AND version=?",r.decision(),actor,r.evidence(),exchange,id,r.expectedVersion());
            store.audit(actor,"SUPPORT",id,r.decision(),r.expectedVersion()+1,r.evidence());return store.jdbc.queryForMap("SELECT * FROM support_application WHERE application_id=?",id);
        });
    }
    public Object mine(String user){return store.central(()->Map.of("applications",store.jdbc.queryForList("SELECT * FROM support_application WHERE user_id=? ORDER BY submitted_at DESC LIMIT 50",user),"exchanges",store.jdbc.queryForList("SELECT * FROM resource_exchange WHERE user_id=? ORDER BY accepted_at DESC LIMIT 50",user).stream().map(this::safeExchange).toList()));}
    public Object pending(){return store.central(()->store.jdbc.queryForList("SELECT * FROM support_application WHERE state='PENDING' ORDER BY submitted_at LIMIT 50"));}
    public Object cancel(String user,String id){
        store.centralTransaction(()->{if(store.jdbc.update("UPDATE resource_exchange SET state='CANCELLING' WHERE user_id=? AND exchange_id=? AND state='PREPARED'",user,id)!=1)throw AssetCommands.invalid("只有尚未开始履约的兑换可以取消；其余请查原兑换");return null;});return Map.of("state","CANCELLING","exchangeId",id);
    }
    /** Called only by message-job through the maintenance RPC. */
    public int recover(int limit){int count=0;for(var original:store.central(()->store.jdbc.queryForList("SELECT e.* FROM resource_exchange e WHERE state IN ('PREPARED','CLAIMING','CANCELLING') AND "+com.dyx.market.infrastructure.workflow.WorkflowRetry.filter("EXCHANGE","e.exchange_id")+" ORDER BY accepted_at LIMIT ?",limit))){try{
        String id=(String)original.get("exchange_id");var grant=store.decode((String)original.get("grant_request"),EntitlementGrantDTO.class);
        boolean cancel="CANCELLING".equals(original.get("state"));
        if(!cancel&&"PREPARED".equals(original.get("state"))&&store.central(()->store.jdbc.update("UPDATE resource_exchange SET state='CLAIMING' WHERE exchange_id=? AND state='PREPARED'",id))!=1)continue;
        var receipt=cancel?account.cancel(grant):account.grant(grant);if(!java.util.Set.of("GRANTED","CANCELLED","REJECTED").contains(receipt.getState()))continue;
        store.centralTransaction(()->{
            var row=store.jdbc.queryForMap("SELECT * FROM resource_exchange WHERE exchange_id=? FOR UPDATE",id);if(java.util.Set.of("GRANTED","CANCELLED","REJECTED").contains(row.get("state")))return null;
            if(store.jdbc.update("UPDATE resource_product SET held_grants=held_grants-1,granted_count=granted_count+? WHERE product_id=? AND version=? AND held_grants>0","GRANTED".equals(receipt.getState())?1:0,row.get("product_id"),row.get("product_version"))!=1)throw new IllegalStateException("Resource product hold mismatch");
            Long confirmedAt="GRANTED".equals(receipt.getState())?System.currentTimeMillis():null;
            store.jdbc.update("UPDATE resource_exchange SET state=?,credit_order_id=?,granted_at=?,grant_confirmed_at=COALESCE(grant_confirmed_at,?) WHERE exchange_id=?",receipt.getState(),receipt.getCreditOrderId(),receipt.getGrantedAt(),confirmedAt,id);
            if("SUPPORT".equals(row.get("kind")))store.jdbc.update("UPDATE support_application SET state=? WHERE exchange_id=? AND state='APPROVED'",receipt.getState(),id);return null;
        });store.central(()->{store.recoveryDone("EXCHANGE",id);return null;});count++;
    }catch(RuntimeException ignored){store.central(()->{store.recoveryFailed("EXCHANGE",(String)original.get("exchange_id"));return null;});}}return count;}
    private Map<String,Object> safeExchange(Map<String,Object> value){var result=new java.util.LinkedHashMap<>(value);var grant=store.decode((String)result.remove("grant_request"),EntitlementGrantDTO.class);result.put("batchId",grant.getBatchId());result.put("model",grant.getModel());result.put("units",grant.getUnits());result.put("priceCredit",grant.getPriceCredit());result.put("expiresAt",grant.getExpiresAt());return result;}
    private void lockUser(String user){store.jdbc.queryForList("SELECT user_id FROM auth_user WHERE user_id=? FOR UPDATE",user);}
}
