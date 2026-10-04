package com.dyx.market.chatbot.invocation;

import com.dyx.market.chatbot.provider.AiProviderAdapter;
import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.trigger.api.dto.AssetReserveRequestDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.util.List;
import java.util.function.Supplier;

@Repository
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
public class InvocationRepository {
    public record Invocation(String id,String user,String requestId,String requestHash,String keyId,String state,
        AiRequests.Invoke request,ModelSnapshot model,AssetReserveRequestDTO asset,String assetHash,
        AiProviderAdapter.Result result,ModelSnapshot.Metered measured,String error,long acceptedAt,long executionDeadline,long settledAt) { }
    public record Chunk(long sequence,String content) { }
    private final JdbcTemplate jdbc;private final IDBRouterStrategy router;private final TransactionTemplate transactions;
    private final ObjectMapper json;private final RowMapper<Invocation> row;
    public InvocationRepository(@Qualifier("mysqlDataSource") DataSource source,IDBRouterStrategy router,TransactionTemplate transactions,ObjectMapper json) {
        this.jdbc=new JdbcTemplate(source);this.router=router;this.transactions=transactions;this.json=json;
        this.row=(rs,n)->new Invocation(rs.getString("invocation_id"),rs.getString("user_id"),rs.getString("request_id"),rs.getString("request_hash"),rs.getString("key_id"),rs.getString("state"),
            decode(rs.getString("request_json"),AiRequests.Invoke.class),decode(rs.getString("model_snapshot"),ModelSnapshot.class),decode(rs.getString("asset_request"),AssetReserveRequestDTO.class),rs.getString("asset_hash"),
            decode(rs.getString("result_json"),AiProviderAdapter.Result.class),decode(rs.getString("measured_json"),ModelSnapshot.Metered.class),rs.getString("error_code"),rs.getLong("accepted_at"),rs.getLong("execution_deadline"),rs.getLong("settled_at"));
    }
    public Invocation createOrFind(Invocation i) {
        return user(i.user(),()->transactions.execute(tx->{
            var gate=lockRequest(i.user(),i.requestId(),i.requestHash());
            if("REJECTED".equals(gate.get("state")))throw new com.dyx.market.types.exception.AppException("AI_NOT_ACCEPTED",(String)gate.get("reason"));
            Invocation existing=findRequest(i.user(),i.requestId());
            if(existing!=null)return existing;
            try {
                jdbc.update("""
                    INSERT INTO ai_invocation (invocation_id,user_id,request_id,request_hash,key_id,state,
                      request_json,model_snapshot,asset_request,asset_hash,accepted_at,execution_deadline)
                    VALUES (?,?,?,?,?,'CREATED',?,?,?,?,?,?)
                    """,i.id(),i.user(),i.requestId(),i.requestHash(),i.keyId(),encode(i.request()),encode(i.model()),encode(i.asset()),i.assetHash(),i.acceptedAt(),i.executionDeadline());
            }catch(DuplicateKeyException e){Invocation original=findRequest(i.user(),i.requestId());if(original==null)throw e;return original;}
            jdbc.update("UPDATE ai_request_gate SET state='ACCEPTED',invocation_id=? WHERE user_id=? AND request_id=?",i.id(),i.user(),i.requestId());
            return findRequest(i.user(),i.requestId());
        }));
    }
    /** Closing an absent request and accepting it serialize on the same original request key. */
    public Invocation rejectOrFind(String user,String request,String hash,String reason) {
        return user(user,()->transactions.execute(tx->{
            lockRequest(user,request,hash);
            Invocation existing=first(jdbc.query("SELECT * FROM ai_invocation WHERE user_id=? AND request_id=? FOR UPDATE",row,user,request));
            if(existing!=null)return existing;
            String bounded=reason==null?"请求尚未接受":reason.substring(0,Math.min(reason.length(),300));
            jdbc.update("UPDATE ai_request_gate SET state='REJECTED',reason=? WHERE user_id=? AND request_id=? AND state='OPEN'",bounded,user,request);
            return null;
        }));
    }
    private java.util.Map<String,Object> lockRequest(String user,String request,String hash) {
        jdbc.update("INSERT INTO ai_request_gate (user_id,request_id,input_hash,state) VALUES (?,?,?,'OPEN') ON DUPLICATE KEY UPDATE user_id=ai_request_gate.user_id",user,request,hash);
        var gate=jdbc.queryForMap("SELECT * FROM ai_request_gate WHERE user_id=? AND request_id=? FOR UPDATE",user,request);
        if(!hash.equals(gate.get("input_hash")))throw com.dyx.market.trigger.api.support.AssetCommands.invalid("相同请求编号不能替换原内容");
        return gate;
    }
    public Invocation findRequest(String user,String request) {return user(user,()->first(jdbc.query("SELECT * FROM ai_invocation WHERE user_id=? AND request_id=?",row,user,request)));}
    public Invocation find(String user,String id) {return user(user,()->first(jdbc.query("SELECT * FROM ai_invocation WHERE user_id=? AND invocation_id=?",row,user,id)));}
    public List<Invocation> list(String user,String key,long before,int limit) {
        return user(user,()->key==null?jdbc.query("SELECT * FROM ai_invocation WHERE user_id=? AND accepted_at<? ORDER BY accepted_at DESC,invocation_id DESC LIMIT ?",row,user,before,limit)
            :jdbc.query("SELECT * FROM ai_invocation WHERE user_id=? AND key_id=? AND accepted_at<? ORDER BY accepted_at DESC,invocation_id DESC LIMIT ?",row,user,key,before,limit));
    }
    public boolean move(Invocation i,String from,String to) {return user(i.user(),()->jdbc.update("UPDATE ai_invocation SET state=?,update_time=CURRENT_TIMESTAMP(3) WHERE user_id=? AND invocation_id=? AND state=?",to,i.user(),i.id(),from)==1);}
    public boolean beginAttempt(Invocation i) {
        return user(i.user(),()->transactions.execute(tx->{
            if(!move(i,"ARMED","RUNNING"))return false;
            jdbc.update("INSERT INTO ai_provider_attempt (invocation_id,user_id,attempt_no,state,currency) VALUES (?,?,1,'RUNNING',?)",i.id(),i.user(),i.model().currency());
            return true;
        }));
    }
    public void result(Invocation i,AiProviderAdapter.Result result,ModelSnapshot.Metered measured,String error) {
        user(i.user(),()->transactions.executeWithoutResult(tx->{
            String next=result!=null&&measured==null?"USAGE_PENDING":result!=null?"RESULT_PENDING":"REJECTED_PENDING";
            int changed=jdbc.update("""
                UPDATE ai_invocation SET state=?,result_json=?,measured_json=?,error_code=?,update_time=CURRENT_TIMESTAMP(3)
                WHERE user_id=? AND invocation_id=? AND state IN ('RUNNING','UNKNOWN','USAGE_PENDING')
                """,next,encode(result),encode(measured),error,i.user(),i.id());
            if(changed!=1)return;
            jdbc.update("UPDATE ai_provider_attempt SET state=?,provider_request_id=?,usage_json=?,actual_cost=? WHERE user_id=? AND invocation_id=? AND attempt_no=1",
                next,result==null?null:result.providerRequestId(),result==null?null:encode(result.usage()),result==null?java.math.BigDecimal.ZERO:measured==null?null:measured.cost(),i.user(),i.id());
            if(!"USAGE_PENDING".equals(next))jdbc.update("INSERT IGNORE INTO ai_settlement_outbox (user_id,invocation_id,state) VALUES (?,?,'PENDING')",i.user(),i.id());
        }));
    }
    public void unknown(Invocation i){user(i.user(),()->transactions.executeWithoutResult(tx->{
        if(move(i,"RUNNING","UNKNOWN"))jdbc.update("UPDATE ai_provider_attempt SET state='UNKNOWN' WHERE user_id=? AND invocation_id=?",i.user(),i.id());
    }));}
    public void settled(Invocation i,boolean success) {
        user(i.user(),()->transactions.executeWithoutResult(tx->{
            jdbc.update("UPDATE ai_invocation SET state=?,settled_at=?,update_time=CURRENT_TIMESTAMP(3) WHERE user_id=? AND invocation_id=? AND state IN ('RESULT_PENDING','REJECTED_PENDING','RELEASING')",
                success?"SETTLED":"REJECTED",System.currentTimeMillis(),i.user(),i.id());
            jdbc.update("UPDATE ai_settlement_outbox SET state='DONE' WHERE user_id=? AND invocation_id=?",i.user(),i.id());
            jdbc.update("UPDATE ai_provider_attempt SET state=? WHERE user_id=? AND invocation_id=?",success?"SETTLED":"REJECTED",i.user(),i.id());
        }));
    }
    public void chunk(Invocation i,long sequence,String content) {
        if(sequence>16384 || content.length()>262144)throw new IllegalStateException("Bounded stream capacity exceeded");
        user(i.user(),()->jdbc.update("INSERT INTO ai_stream_chunk (user_id,invocation_id,sequence_no,content) VALUES (?,?,?,?)",i.user(),i.id(),sequence,content));
    }
    public List<Chunk> chunks(String user,String id,long after,int limit){return user(user,()->jdbc.query("SELECT sequence_no,content FROM ai_stream_chunk WHERE user_id=? AND invocation_id=? AND sequence_no>? ORDER BY sequence_no LIMIT ?",(rs,n)->new Chunk(rs.getLong(1),rs.getString(2)),user,id,after,limit));}
    public List<Invocation> recoverable(int db,int limit) {return DBRouterTemplate.executeOnDb(router,db,()->jdbc.query("SELECT i.* FROM ai_invocation i WHERE state IN ('CREATED','RESERVING','READY','ACTIVATING','ARMED','RUNNING','RELEASING','RESULT_PENDING','REJECTED_PENDING','WAIVE_PENDING') AND "+com.dyx.market.infrastructure.workflow.WorkflowRetry.filter("AI","i.invocation_id")+" AND execution_deadline<? ORDER BY execution_deadline LIMIT ?",row,System.currentTimeMillis(),limit));}
    public List<Invocation> settledForFacts(int db,int limit) {return DBRouterTemplate.executeOnDb(router,db,()->jdbc.query("SELECT i.* FROM ai_invocation i WHERE state='SETTLED' AND fact_dispatched=0 AND "+com.dyx.market.infrastructure.workflow.WorkflowRetry.filter("AI_FACT","i.invocation_id")+" ORDER BY settled_at LIMIT ?",row,limit));}
    public void factDispatched(Invocation i){user(i.user(),()->transactions.executeWithoutResult(tx->{jdbc.update("UPDATE ai_invocation SET fact_dispatched=1 WHERE user_id=? AND invocation_id=? AND state='SETTLED'",i.user(),i.id());new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).complete("AI_FACT",i.id());}));}
    public void factFailure(Invocation i){user(i.user(),()->new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).failed("AI_FACT",i.id(),"OWNER_EVENT_CONFIRMATION_PENDING"));}
    public Invocation resolve(String user,String id,String resolution,String actor,String evidence,String evidenceHash,AiProviderAdapter.Result result){
        return user(user,()->transactions.execute(tx->{
            var locked=jdbc.query("SELECT * FROM ai_invocation WHERE user_id=? AND invocation_id=? FOR UPDATE",row,user,id);if(locked.isEmpty())throw com.dyx.market.trigger.api.support.AssetCommands.invalid("原调用不存在");var original=locked.get(0);
            var prior=jdbc.queryForList("SELECT resolution_id,evidence_hash,resolved_result FROM ai_resolution_audit WHERE user_id=? AND invocation_id=?",user,id);
            if(!prior.isEmpty()){
                if(!resolution.equals(prior.get(0).get("resolution_id"))||!evidenceHash.equals(prior.get(0).get("evidence_hash"))||!java.util.Objects.equals(result,decode((String)prior.get(0).get("resolved_result"),AiProviderAdapter.Result.class)))throw com.dyx.market.trigger.api.support.AssetCommands.invalid("原人工结算事实不能改写");return original;
            }
            if(!java.util.Set.of("UNKNOWN","USAGE_PENDING").contains(original.state()))throw com.dyx.market.trigger.api.support.AssetCommands.invalid("仅未知结果或待确认用量允许人工核实");
            if("USAGE_PENDING".equals(original.state())&&result==null)throw com.dyx.market.trigger.api.support.AssetCommands.invalid("已交付回答不能判定为未执行；需要核实原用量");
            if("USAGE_PENDING".equals(original.state())&&result!=null&&(!java.util.Objects.equals(original.result().providerRequestId(),result.providerRequestId())||!java.util.Objects.equals(original.result().answer(),result.answer())))throw com.dyx.market.trigger.api.support.AssetCommands.invalid("已交付回答和供应商编号不能替换");
            ModelSnapshot.Metered meter=result==null?null:original.model().meter(result.usage(),original.request().maximumOutputTokens());if(result!=null&&meter==null)throw com.dyx.market.trigger.api.support.AssetCommands.invalid("确认用量须完整且不超过原上界");
            jdbc.update("INSERT INTO ai_resolution_audit (user_id,invocation_id,resolution_id,actor,evidence,evidence_hash,outcome,resolved_result,resolved_at) VALUES (?,?,?,?,?,?,?,?,?)",user,id,resolution,actor,evidence,evidenceHash,result==null?"CONFIRMED_NOT_EXECUTED":"CONFIRMED_RESULT",encode(result),System.currentTimeMillis());
            result(original,result,meter,null);return find(user,id);
        }));
    }
    public Invocation waive(String user,String id,String resolution,String actor,String evidence,String hash){return user(user,()->transactions.execute(tx->{
        var rows=jdbc.query("SELECT * FROM ai_invocation WHERE user_id=? AND invocation_id=? FOR UPDATE",row,user,id);if(rows.isEmpty())throw com.dyx.market.trigger.api.support.AssetCommands.invalid("原调用不存在");var i=rows.get(0);
        var prior=jdbc.queryForList("SELECT resolution_id,evidence_hash,outcome FROM ai_resolution_audit WHERE user_id=? AND invocation_id=?",user,id);if(!prior.isEmpty()){if(!resolution.equals(prior.get(0).get("resolution_id"))||!hash.equals(prior.get(0).get("evidence_hash"))||!"PLATFORM_DISPUTE_WAIVER".equals(prior.get(0).get("outcome")))throw com.dyx.market.trigger.api.support.AssetCommands.invalid("原核实或争议处理不能改写");return i;}
        if(!java.util.Set.of("UNKNOWN","USAGE_PENDING").contains(i.state())||!"controlled".equals(i.model().provider())&&System.currentTimeMillis()-i.acceptedAt()<86400000)throw com.dyx.market.trigger.api.support.AssetCommands.invalid("真实调用须待核实满24小时后，由平台承担争议差额");
        jdbc.update("INSERT INTO ai_resolution_audit (user_id,invocation_id,resolution_id,actor,evidence,evidence_hash,outcome,resolved_at) VALUES (?,?,?,?,?,?,'PLATFORM_DISPUTE_WAIVER',?)",user,id,resolution,actor,evidence,hash,System.currentTimeMillis());
        jdbc.update("UPDATE ai_invocation SET state='WAIVE_PENDING',error_code='PLATFORM_DISPUTE_WAIVER' WHERE user_id=? AND invocation_id=?",user,id);jdbc.update("INSERT IGNORE INTO ai_settlement_outbox (user_id,invocation_id,state) VALUES (?,?,'PENDING')",user,id);return find(user,id);
    }));}
    public void waived(Invocation i){user(i.user(),()->transactions.executeWithoutResult(tx->{jdbc.update("UPDATE ai_invocation SET state='WAIVED',settled_at=? WHERE user_id=? AND invocation_id=? AND state='WAIVE_PENDING'",System.currentTimeMillis(),i.user(),i.id());jdbc.update("UPDATE ai_provider_attempt SET state='UNKNOWN_CLOSED' WHERE user_id=? AND invocation_id=?",i.user(),i.id());jdbc.update("UPDATE ai_settlement_outbox SET state='DONE' WHERE user_id=? AND invocation_id=?",i.user(),i.id());}));}
    public void recoveryFailure(Invocation i){user(i.user(),()->new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).failed("AI",i.id(),"OWNER_CONFIRMATION_PENDING"));}
    public void resume(String user,String id){user(user,()->new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).complete("AI",id));}
    public Invocation resumeSettlement(String actor,String user,String id,String request,String evidence){return user(user,()->transactions.execute(tx->{
        var rows=jdbc.query("SELECT * FROM ai_invocation WHERE user_id=? AND invocation_id=? FOR UPDATE",row,user,id);if(rows.isEmpty())throw com.dyx.market.trigger.api.support.AssetCommands.invalid("原调用不存在");var original=rows.get(0);
        if(!java.util.Set.of("RELEASING","RESULT_PENDING","REJECTED_PENDING","WAIVE_PENDING","SETTLED","REJECTED","WAIVED").contains(original.state()))throw com.dyx.market.trigger.api.support.AssetCommands.invalid("仅已确定的结算或释放可接续，未知执行须先核实");
        String hash;
        try{hash=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(encode(java.util.List.of(actor,user,id,request,evidence)).getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
        var previous=jdbc.queryForList("SELECT input_hash FROM workflow_resume_audit WHERE user_id=? AND recovery_owner='AI' AND object_id=? AND request_id=?",user,id,request);
        if(!previous.isEmpty()){if(!hash.equals(previous.get(0).get("input_hash")))throw com.dyx.market.trigger.api.support.AssetCommands.invalid("原接续命令的证据不能替换");}
        else jdbc.update("INSERT INTO workflow_resume_audit (audit_id,user_id,recovery_owner,object_id,request_id,actor,evidence,input_hash,resumed_at) VALUES (?,?,'AI',?,?,?,?,?,?)","resume_"+java.util.UUID.randomUUID().toString().replace("-",""),user,id,request,actor,evidence,hash,System.currentTimeMillis());
        new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).complete("AI",id);
        new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).complete("AI_FACT",id);
        return original;
    }));}
    public List<Invocation> manualQueue(int db,int limit){return DBRouterTemplate.executeOnDb(router,db,()->jdbc.query("SELECT i.* FROM ai_invocation i WHERE i.state IN ('UNKNOWN','USAGE_PENDING','WAIVE_PENDING') OR EXISTS (SELECT 1 FROM workflow_recovery r WHERE r.recovery_owner IN ('AI','AI_FACT') AND r.object_id=i.invocation_id AND r.manual_pending=true) ORDER BY accepted_at LIMIT ?",row,limit));}
    private <T>T user(String user,Supplier<T> action){return DBRouterTemplate.executeOnShard(router,user,action);}
    private void user(String user,Runnable action){DBRouterTemplate.executeOnShard(router,user,action);}
    private <T>T decode(String value,Class<T> type){if(value==null)return null;try{return json.readValue(value,type);}catch(Exception e){throw new IllegalStateException("Invocation snapshot corrupt",e);}}
    private String encode(Object value){if(value==null)return null;try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException("Cannot encode invocation snapshot",e);}}
    private static <T>T first(List<T> list){return list.isEmpty()?null:list.get(0);}
}
