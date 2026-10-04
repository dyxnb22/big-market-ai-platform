package com.dyx.market.chatbot.invocation;

import com.dyx.market.chatbot.provider.AiProviderAdapter;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import com.dyx.market.trigger.api.support.AssetCommands;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

@RestController
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
@RequestMapping("/api/${app.config.api-version:v1}/ai/operations")
public class CatalogOperationsController {
    public record Capacity(String resourceId,String currency,int maximumSlots,BigDecimal costBudget) { }
    public record IdentityReconciliation(String evidence) { }
    private final AiIdentity identity;private final ModelCatalog catalog;private final AiProviderAdapter adapter;
    private final ObjectMapper json;private final JdbcTemplate jdbc;private final TransactionTemplate transactions;
    public CatalogOperationsController(AiIdentity identity,ModelCatalog catalog,AiProviderAdapter adapter,ObjectMapper json,@Qualifier("aiCatalogDataSource") DataSource source){
        this.identity=identity;this.catalog=catalog;this.adapter=adapter;this.json=json;this.jdbc=new JdbcTemplate(source);this.transactions=new TransactionTemplate(new DataSourceTransactionManager(source));
    }
    @PostMapping("/capacities") public Response<Void> capacity(@RequestHeader("Authorization") String token,@RequestBody Capacity c) {
        String actor=identity.operations(token);AssetCommands.identifier(c.resourceId(),64);
        if(c.maximumSlots()<1||c.maximumSlots()>32||c.currency()==null||!c.currency().matches("[A-Z]{3,8}"))throw AssetCommands.invalid("供应商并发或币种非法");
        BigDecimal budget=AssetCommands.amount(c.costBudget());
        transactions.executeWithoutResult(tx->{
            jdbc.update("INSERT IGNORE INTO supplier_capacity (resource_id,currency,state,maximum_slots,cost_budget) VALUES (?,?,'PAUSED',?,?)",c.resourceId(),c.currency(),c.maximumSlots(),budget);
            if(jdbc.update("UPDATE supplier_capacity SET maximum_slots=?,cost_budget=? WHERE resource_id=? AND currency=? AND held_slots<=? AND held_cost+used_cost<=?",
                    c.maximumSlots(),budget,c.resourceId(),c.currency(),c.maximumSlots(),budget)!=1)throw AssetCommands.invalid("容量变更不能覆盖在途或已确认成本");
            audit(actor,"SUPPLIER_CAPACITY",c.resourceId(),"PUBLISH","currency="+c.currency()+", slots="+c.maximumSlots()+", costBudget="+budget);
        });return ApiResponses.ok();
    }
    @PostMapping("/capacities/{id}/state") public Response<Void> capacityState(@RequestHeader("Authorization") String token,@PathVariable String id,@RequestParam String state){
        String actor=identity.operations(token);AssetCommands.identifier(id,64);if(!Set.of("ACTIVE","PAUSED").contains(state))throw AssetCommands.invalid("资源状态非法");
        transactions.executeWithoutResult(tx->{if(jdbc.update("UPDATE supplier_capacity SET state=? WHERE resource_id=?",state,id)!=1)throw AssetCommands.invalid("资源不存在");audit(actor,"SUPPLIER_CAPACITY",id,state,"Current operator changed new-call admission");});return ApiResponses.ok();
    }
    @PostMapping("/models") public Response<Void> publish(@RequestHeader("Authorization") String token,@RequestBody ModelSnapshot input) {
        String actor=identity.operations(token);
        if(input==null)throw AssetCommands.invalid("模型快照不能为空");
        ModelSnapshot model=input.withBaseUrl(adapter.validateBaseUrl(input.baseUrl()));
        validate(model);String encoded;
        try{encoded=json.writeValueAsString(model);}catch(Exception e){throw AssetCommands.invalid("模型快照非法");}
        transactions.executeWithoutResult(tx->{
            jdbc.query("SELECT resource_id FROM supplier_capacity WHERE resource_id=? AND currency=? FOR UPDATE",(rs,n)->rs.getString(1),model.resourceId(),model.currency());
            catalog.bindPhysical(model);
            if(jdbc.queryForObject("SELECT COUNT(*) FROM supplier_capacity WHERE resource_id=? AND currency=?",Integer.class,model.resourceId(),model.currency())!=1)throw AssetCommands.invalid("模型须引用已有相同币种资源预算");
            List<String> prior=jdbc.query("SELECT snapshot_json FROM ai_model_version WHERE model_id=? AND version=?",(rs,n)->rs.getString(1),model.model(),model.version());
            if(!prior.isEmpty()) {
                try{if(!json.readTree(prior.get(0)).equals(json.readTree(encoded)))throw AssetCommands.invalid("价格版本已存在且不可改写");}
                catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException(e);}
            }else jdbc.update("INSERT INTO ai_model_version (model_id,version,snapshot_json,published_by,published_at) VALUES (?,?,?,?,?)",model.model(),model.version(),encoded,actor,System.currentTimeMillis());
            jdbc.update("INSERT INTO ai_model (model_id,version,state,snapshot_json,published_by) VALUES (?,?,'ACTIVE',?,?) ON DUPLICATE KEY UPDATE version=VALUES(version),snapshot_json=VALUES(snapshot_json),state='ACTIVE',published_by=VALUES(published_by)",model.model(),model.version(),encoded,actor);
            audit(actor,"AI_MODEL",model.model(),"PUBLISH","version="+model.version()+", physical="+model.resourceId());
        });return ApiResponses.ok();
    }
    @PostMapping("/models/{id}/pause") public Response<Void> pause(@RequestHeader("Authorization") String token,@PathVariable String id){String actor=identity.operations(token);transactions.executeWithoutResult(tx->{if(jdbc.update("UPDATE ai_model SET state='PAUSED' WHERE model_id=?",id)!=1)throw AssetCommands.invalid("模型不存在");audit(actor,"AI_MODEL",id,"PAUSE","Current operator paused new calls");});return ApiResponses.ok();}
    @PostMapping("/models/{id}/identity") public Response<Void> reconcileIdentity(@RequestHeader("Authorization")String token,@PathVariable String id,@RequestBody IdentityReconciliation input){
        String actor=identity.operations(token);if(input==null||input.evidence()==null||input.evidence().isBlank()||input.evidence().length()>1800)throw AssetCommands.invalid("旧物理身份归一须有核对依据");
        transactions.executeWithoutResult(tx->{var model=catalog.reconcilePhysical(id);audit(actor,"SUPPLIER_IDENTITY",model.resourceId(),"RECONCILE",input.evidence());});return ApiResponses.ok();
    }
    @GetMapping public Response<?> records(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->{identity.operations(token);return java.util.Map.of("models",jdbc.queryForList("SELECT model_id,version,state,published_by FROM ai_model ORDER BY model_id LIMIT 100"),"capacities",jdbc.queryForList("SELECT resource_id,currency,state,maximum_slots,held_slots,cost_budget,held_cost,used_cost FROM supplier_capacity ORDER BY resource_id LIMIT 100"));});}
    private void audit(String actor,String type,String id,String action,String evidence){jdbc.update("INSERT INTO platform_audit (actor,object_type,object_id,action,object_version,evidence,occurred_at) VALUES (?,?,?,?,0,?,?)",actor,type,id,action,evidence,System.currentTimeMillis());}
    private void validate(ModelSnapshot m) {
        if(m==null || m.model()==null || !m.model().matches("[A-Za-z0-9._:/-]{1,128}") || m.version()==null || !m.version().matches("[A-Za-z0-9._-]{1,64}")
                || !("deepseek".equals(m.provider())&&"deepseek@1".equals(m.protocolVersion())||"controlled".equals(m.provider())&&"controlled@1".equals(m.protocolVersion())&&com.dyx.market.chatbot.provider.RoutingAiProviderAdapter.supportsControlledModel(m.model())) || m.billingMode()==null || !Set.of("FIXED","TOKENS").contains(m.billingMode())
                || !m.supportsUsage() || m.maximumInputBytes()<1 || m.maximumInputBytes()>131072 || m.maximumInputTokens()<1 || m.maximumInputTokens()>1000000
                || m.maximumInputTokens()<m.maximumInputBytes()+128*32+1024 || m.maximumOutputTokens()<1 || m.maximumOutputTokens()>8192 || m.currency()==null || !m.currency().matches("[A-Z]{3,8}"))throw AssetCommands.invalid("模型上界须覆盖正文、角色和协议开销");
        AssetCommands.identifier(m.resourceId(),64);
        if(!"EVIDENCE_THEN_PLATFORM_WAIVER_AFTER_24H".equals(m.missingUsagePolicy()))throw AssetCommands.invalid("当前协议仅发布核验证据、24小时后平台承担争议差额的合同");
        for(BigDecimal p:new BigDecimal[]{m.fixedCredit(),m.inputCredit(),m.outputCredit(),m.cacheReadCredit(),m.cacheWriteCredit(),m.inputCost(),m.outputCost(),m.cacheReadCost(),m.cacheWriteCost()})AssetCommands.amount(p);
        if(m.cacheWriteCredit().signum()!=0||m.cacheWriteCost().signum()!=0)throw AssetCommands.invalid("DeepSeek 协议不支持独立缓存写入计费");
        if("controlled".equals(m.provider())&&m.maximumCost(m.maximumOutputTokens()).signum()!=0)throw AssetCommands.invalid("受控模拟不能记录真实供应商成本");
        AssetCommands.amount(m.maximumCredit(m.maximumOutputTokens()));AssetCommands.amount(m.maximumCost(m.maximumOutputTokens()));
        adapter.validateBaseUrl(m.baseUrl());catalog.credential(m);
    }
}
