package com.dyx.market.chatbot.invocation;

import com.dyx.market.trigger.api.support.AssetCommands;
import com.dyx.market.types.security.SupplierResourceIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import javax.sql.DataSource;
import java.util.List;

@Repository
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
public class ModelCatalog {
    private final JdbcTemplate jdbc;private final ObjectMapper json;private final Environment environment;
    public ModelCatalog(@Qualifier("aiCatalogDataSource") DataSource source,ObjectMapper json,Environment environment) {
        this.jdbc=new JdbcTemplate(source);this.json=json;this.environment=environment;
    }
    public List<ModelSnapshot> list() {
        return jdbc.query("SELECT snapshot_json FROM ai_model WHERE state='ACTIVE' ORDER BY model_id",(rs,n)->decode(rs.getString(1))).stream().map(this::withOffer).toList();
    }
    public ModelSnapshot resolve(String model) {
        List<ModelSnapshot> rows=jdbc.query("SELECT snapshot_json FROM ai_model WHERE model_id=? AND state='ACTIVE'",(rs,n)->decode(rs.getString(1)),model);
        if(rows.size()!=1)throw AssetCommands.invalid("模型尚未开放或已经暂停");
        if(!available(rows.get(0)))throw AssetCommands.invalid("授权资源已暂停或授权窗口已结束");
        bindPhysical(rows.get(0));return withOffer(rows.get(0));
    }
    public String credential(ModelSnapshot model) {
        if("controlled".equals(model.provider()))return "controlled-no-credential";
        if(model.secretRef()!=null&&model.secretRef().startsWith("resource:")){
            String id=model.secretRef().substring(9);var rows=jdbc.queryForList("SELECT base_url,physical_id,encrypted_secret FROM contributed_resource WHERE resource_id=?",id);
            if(rows.size()!=1||!SupplierResourceIdentity.canonicalBaseUrl(model.baseUrl()).equals(SupplierResourceIdentity.canonicalBaseUrl((String)rows.get(0).get("base_url")))||!model.resourceId().equals(rows.get(0).get("physical_id")))throw new IllegalStateException("Supplier resource binding is invalid");
            return new com.dyx.market.types.security.ResourceSecretCodec(environment.getProperty("platform.resources.master-key")).decrypt((String)rows.get(0).get("encrypted_secret"),id);
        }
        if(model.secretRef()==null || !model.secretRef().matches("[A-Z][A-Z0-9_]{0,63}"))throw new IllegalStateException("Invalid supplier credential reference");
        String secret=environment.getProperty(model.secretRef());
        if(secret==null||secret.isBlank())throw new IllegalStateException("Supplier credential is unavailable");
        return secret;
    }
    public boolean available(ModelSnapshot model){
        if(model.secretRef()==null||!model.secretRef().startsWith("resource:"))return true;long now=System.currentTimeMillis();
        return !jdbc.queryForList("SELECT resource_id FROM contributed_resource WHERE resource_id=? AND state='ACTIVE' AND starts_at<=? AND ends_at>?",model.secretRef().substring(9),now,now).isEmpty();
    }
    public void bindPhysical(ModelSnapshot model){
        if("controlled".equals(model.provider()))return;
        String secret=credential(model),fingerprint=SupplierResourceIdentity.fingerprint(model.baseUrl(),secret);
        adoptLegacyIdentity(model,secret,fingerprint);
        // Unknown legacy aliases cannot safely coexist with a new identity. Drain/reconcile them before new admissions.
        if(!jdbc.queryForList("SELECT resource_id FROM supplier_physical_identity WHERE canonical_fingerprint IS NULL LIMIT 1").isEmpty())throw AssetCommands.invalid("旧物理资源身份尚未归一，请先沿原目录核对；原在途结算继续保留");
        jdbc.update("INSERT IGNORE INTO supplier_physical_identity (credential_fingerprint,canonical_fingerprint,resource_id) VALUES (?,?,?)",fingerprint,fingerprint,model.resourceId());
        var bindings=jdbc.queryForList("SELECT resource_id FROM supplier_physical_identity WHERE canonical_fingerprint=?",fingerprint);
        String existing=bindings.size()==1?(String)bindings.get(0).get("resource_id"):null;
        if(!model.resourceId().equals(existing))throw AssetCommands.invalid("同一供应商凭证的逻辑模型须共用原物理容量编号");
        if(!available(model))throw AssetCommands.invalid("贡献资源未审核通过或授权时窗不适用");
    }
    /** Deliberate migration action also works for a paused model; it never raises capacity or changes its ID. */
    public ModelSnapshot reconcilePhysical(String modelId){
        if(modelId==null||!modelId.matches("[A-Za-z0-9._:/-]{1,128}"))throw AssetCommands.invalid("原模型编号非法");
        var models=jdbc.query("SELECT snapshot_json FROM ai_model WHERE model_id=?",(rs,n)->decode(rs.getString(1)),modelId);
        if(models.size()!=1)throw AssetCommands.invalid("原模型目录不存在");
        var model=models.get(0);if("controlled".equals(model.provider()))throw AssetCommands.invalid("受控资源不使用供应商凭证身份");
        if(jdbc.queryForList("SELECT resource_id FROM supplier_physical_identity WHERE resource_id=?",model.resourceId()).isEmpty())throw AssetCommands.invalid("原物理身份不存在，请核对旧发布记录");
        String secret=credential(model),fingerprint=SupplierResourceIdentity.fingerprint(model.baseUrl(),secret);
        adoptLegacyIdentity(model,secret,fingerprint);
        var bindings=jdbc.queryForList("SELECT resource_id FROM supplier_physical_identity WHERE canonical_fingerprint=?",fingerprint);
        if(bindings.size()!=1||!model.resourceId().equals(bindings.get(0).get("resource_id")))throw AssetCommands.invalid("原物理资源凭证归一存在冲突");
        return model;
    }
    private void adoptLegacyIdentity(ModelSnapshot model,String secret,String fingerprint){
        var canonical=jdbc.queryForList("SELECT resource_id FROM supplier_physical_identity WHERE canonical_fingerprint=? OR credential_fingerprint=?",fingerprint,fingerprint);
        if(canonical.stream().anyMatch(row->!model.resourceId().equals(row.get("resource_id"))))throw AssetCommands.invalid("同一供应商凭证须共用原物理容量，不能通过地址写法另建预算");
        var original=jdbc.queryForList("SELECT credential_fingerprint,canonical_fingerprint FROM supplier_physical_identity WHERE resource_id=?",model.resourceId());
        if(original.isEmpty()||original.get(0).get("canonical_fingerprint")!=null)return;
        var legacyHashes=new java.util.HashSet<String>();legacyHashes.add(fingerprint);legacyHashes.add(SupplierResourceIdentity.legacyFingerprint(model.baseUrl(),secret));
        for(var previous:jdbc.query("SELECT snapshot_json FROM ai_model WHERE JSON_UNQUOTE(JSON_EXTRACT(snapshot_json,'$.resourceId'))=?",(rs,n)->decode(rs.getString(1)),model.resourceId())){
            if(SupplierResourceIdentity.canonicalBaseUrl(previous.baseUrl()).equals(SupplierResourceIdentity.canonicalBaseUrl(model.baseUrl())))legacyHashes.add(SupplierResourceIdentity.legacyFingerprint(previous.baseUrl(),secret));
        }
        try {
            if(!legacyHashes.contains(original.get(0).get("credential_fingerprint")))throw AssetCommands.invalid("原物理资源凭证无法核对，须先核实原目录绑定");
            jdbc.update("UPDATE supplier_physical_identity SET canonical_fingerprint=? WHERE resource_id=? AND canonical_fingerprint IS NULL",fingerprint,model.resourceId());
        } catch(org.springframework.dao.DuplicateKeyException e) {throw AssetCommands.invalid("同一供应商凭证已绑定其他物理容量，须先核对原资源");}
    }
    private ModelSnapshot withOffer(ModelSnapshot base){long now=System.currentTimeMillis();var rows=jdbc.query("SELECT snapshot_json FROM ai_model_offer WHERE model_id=? AND state='ACTIVE' AND starts_at<=? AND ends_at>? AND accepted_count<maximum_acceptances ORDER BY starts_at LIMIT 1",(rs,n)->decode(rs.getString(1)),base.model(),now,now);return rows.isEmpty()?base:rows.get(0);}
    private ModelSnapshot decode(String value) {try{return json.readValue(value,ModelSnapshot.class);}catch(Exception e){throw new IllegalStateException("Invalid model snapshot",e);}}
}
