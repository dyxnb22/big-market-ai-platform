package com.dyx.market.chatbot.invocation;
import com.dyx.market.trigger.api.support.AssetCommands;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
@Service
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
public class ModelOffers {
    public record Publish(String offerId,ModelSnapshot snapshot,long startsAt,long endsAt,int maximumAcceptances,int maximumPerUser){}
    private final JdbcTemplate jdbc;private final TransactionTemplate transactions;private final ObjectMapper json;private final ModelCatalog catalog;
    public ModelOffers(@Qualifier("aiCatalogDataSource")DataSource source,ObjectMapper json,ModelCatalog catalog){jdbc=new JdbcTemplate(source);transactions=new TransactionTemplate(new DataSourceTransactionManager(source));this.json=json;this.catalog=catalog;}
    public boolean acceptBatch(String user,java.util.List<String> invocations,ModelSnapshot model,long accepted){
        if(invocations==null||invocations.size()!=3||new java.util.HashSet<>(invocations).size()!=3)throw AssetCommands.invalid("工具活动必须持有三个独立步骤名额");
        return Boolean.TRUE.equals(transactions.execute(tx->{
            for(String invocation:invocations){if(!accept(user,invocation,model,accepted)){tx.setRollbackOnly();return false;}}
            return true;
        }));
    }
    public boolean accept(String user,String invocation,ModelSnapshot model,long accepted){return transactions.execute(tx->{
        var offers=jdbc.queryForList("SELECT * FROM ai_model_offer WHERE model_id=? AND price_version=? FOR UPDATE",model.model(),model.version());if(offers.isEmpty())return true;var offer=offers.get(0);
        var existing=jdbc.queryForList("SELECT user_id,offer_id FROM ai_offer_acceptance WHERE invocation_id=?",invocation);if(!existing.isEmpty()){if(!user.equals(existing.get(0).get("user_id"))||!offer.get("offer_id").equals(existing.get(0).get("offer_id")))throw AssetCommands.invalid("原模型活动资格归属冲突");return true;}
        if(!"ACTIVE".equals(offer.get("state"))||accepted<((Number)offer.get("starts_at")).longValue()||accepted>=((Number)offer.get("ends_at")).longValue()||System.currentTimeMillis()-accepted>120000||jdbc.queryForObject("SELECT COUNT(*) FROM ai_offer_acceptance WHERE offer_id=? AND user_id=?",Integer.class,offer.get("offer_id"),user)>=((Number)offer.get("maximum_per_user")).intValue())return false;
        if(jdbc.update("UPDATE ai_model_offer SET accepted_count=accepted_count+1 WHERE offer_id=? AND accepted_count<maximum_acceptances",offer.get("offer_id"))!=1)return false;
        jdbc.update("INSERT INTO ai_offer_acceptance (invocation_id,user_id,offer_id,accepted_at) VALUES (?,?,?,?)",invocation,user,offer.get("offer_id"),accepted);return true;
    });}
    public void publish(String actor,Publish r){
        if(r==null||r.snapshot()==null||r.endsAt()<=r.startsAt()||r.endsAt()-r.startsAt()>7L*86400000||r.endsAt()<=System.currentTimeMillis()||r.maximumAcceptances()<1||r.maximumAcceptances()>10000||r.maximumPerUser()<1||r.maximumPerUser()>r.maximumAcceptances())throw AssetCommands.invalid("模型活动须有不超过七天的窗口及个人、全局名额");AssetCommands.identifier(r.offerId(),64);
        var base=catalog.resolve(r.snapshot().model());if(base.version().equals(r.snapshot().version()))throw AssetCommands.invalid("活动价格须使用独立不可变版本");
        try{
            var original=(com.fasterxml.jackson.databind.node.ObjectNode)json.valueToTree(base);var offered=(com.fasterxml.jackson.databind.node.ObjectNode)json.valueToTree(r.snapshot());
            for(String field:java.util.List.of("version","fixedCredit","inputCredit","outputCredit","cacheReadCredit","cacheWriteCredit")){original.remove(field);offered.remove(field);}if(!original.equals(offered))throw AssetCommands.invalid("活动只能更改用户 P 价格，不能伪称降低上游成本或替换模型能力");
            for(var value:java.util.List.of(r.snapshot().fixedCredit(),r.snapshot().inputCredit(),r.snapshot().outputCredit(),r.snapshot().cacheReadCredit(),r.snapshot().cacheWriteCredit()))AssetCommands.amount(value);
            if(r.snapshot().maximumCredit(r.snapshot().maximumOutputTokens()).compareTo(base.maximumCredit(base.maximumOutputTokens()))>0)throw AssetCommands.invalid("体验活动价格不能高于普通价");
            String encoded=json.writeValueAsString(r.snapshot());transactions.executeWithoutResult(tx->{
                jdbc.queryForList("SELECT model_id FROM ai_model WHERE model_id=? FOR UPDATE",base.model());
                if(!jdbc.queryForList("SELECT offer_id FROM ai_model_offer WHERE offer_id=?",r.offerId()).isEmpty())throw AssetCommands.invalid("活动编号已发布，不能改写或重新发放名额");
                if(!jdbc.queryForList("SELECT offer_id FROM ai_model_offer WHERE model_id=? AND state='ACTIVE' AND starts_at<? AND ends_at>?",base.model(),r.endsAt(),r.startsAt()).isEmpty())throw AssetCommands.invalid("同一模型的活动窗口不能重叠");
                jdbc.update("INSERT INTO ai_model_version (model_id,version,snapshot_json,published_by,published_at) VALUES (?,?,?,?,?)",base.model(),r.snapshot().version(),encoded,actor,System.currentTimeMillis());
                jdbc.update("INSERT INTO ai_model_offer (offer_id,model_id,price_version,snapshot_json,starts_at,ends_at,maximum_acceptances,maximum_per_user,state,published_by) VALUES (?,?,?,?,?,?,?,?,'ACTIVE',?)",r.offerId(),base.model(),r.snapshot().version(),encoded,r.startsAt(),r.endsAt(),r.maximumAcceptances(),r.maximumPerUser(),actor);
                jdbc.update("INSERT INTO platform_audit (actor,object_type,object_id,action,object_version,evidence,occurred_at) VALUES (?,'MODEL_OFFER',?,'PUBLISH',0,?,?)",actor,r.offerId(),"model="+base.model()+", version="+r.snapshot().version(),System.currentTimeMillis());
            });
        }catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException("Cannot encode offer");}
    }
    public Object list(){return jdbc.queryForList("SELECT offer_id,model_id,price_version,starts_at,ends_at,maximum_acceptances,maximum_per_user,accepted_count,state FROM ai_model_offer ORDER BY starts_at DESC LIMIT 50");}
    public void pause(String actor,String id){AssetCommands.identifier(id,64);transactions.executeWithoutResult(tx->{if(jdbc.update("UPDATE ai_model_offer SET state='PAUSED' WHERE offer_id=?",id)!=1)throw AssetCommands.invalid("模型活动不存在");jdbc.update("INSERT INTO platform_audit (actor,object_type,object_id,action,object_version,evidence,occurred_at) VALUES (?,'MODEL_OFFER',?,'PAUSE',0,'Paused new acceptances',?)",actor,id,System.currentTimeMillis());});}
}
