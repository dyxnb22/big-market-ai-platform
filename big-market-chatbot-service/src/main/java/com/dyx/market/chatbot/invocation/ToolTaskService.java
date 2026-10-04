package com.dyx.market.chatbot.invocation;
import com.dyx.market.chatbot.provider.AiProviderAdapter;
import com.dyx.market.chatbot.provider.ProviderCallException;
import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.trigger.api.dto.AssetReserveRequestDTO;
import com.dyx.market.trigger.api.support.AssetCommands;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.function.Supplier;

/** One accepted price, three durable steps, one asset hold and no retry of a started supplier attempt. */
@Service
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
public class ToolTaskService {
    public record Start(String requestId,String model,String priceVersion,String question,boolean useEntitlements,boolean allowCreditFallback){}
    private final JdbcTemplate jdbc;private final IDBRouterStrategy router;private final TransactionTemplate transactions;private final ObjectMapper json;
    private final ModelCatalog catalog;private final AssetClient assets;private final SupplierBudget suppliers;private final AiProviderAdapter adapter;private final ThreadPoolExecutor workers;
    @org.springframework.beans.factory.annotation.Autowired private AiAdmissionGuard admission;
    @org.springframework.beans.factory.annotation.Autowired private ModelOffers offers;
    @Value("${chatbot.tools.enabled:false}")private boolean enabled;
    public ToolTaskService(@Qualifier("mysqlDataSource")DataSource source,IDBRouterStrategy router,TransactionTemplate transactions,ObjectMapper json,ModelCatalog catalog,AssetClient assets,SupplierBudget suppliers,AiProviderAdapter adapter,@Qualifier("aiInvocationWorkers")ThreadPoolExecutor workers){this.jdbc=new JdbcTemplate(source);this.router=router;this.transactions=transactions;this.json=json;this.catalog=catalog;this.assets=assets;this.suppliers=suppliers;this.adapter=adapter;this.workers=workers;}
    public Object quote(String model){var m=catalog.resolve(model);eligibleModel(m);int output=Math.min(512,m.maximumOutputTokens());return Map.of("model",model,"priceVersion",m.version(),"steps",3,"maximumOutputPerStep",output,"maximumCredit",AssetCommands.amount(m.maximumCredit(output).multiply(BigDecimal.valueOf(3))),"maximumQuestionBytes",4000);}
    public Object start(String user,Start r){
        if(r==null||r.question()==null||r.question().isBlank()||r.question().getBytes(StandardCharsets.UTF_8).length>4000)throw AssetCommands.invalid("工具任务的问题须为1至4000 UTF-8 字节");AssetCommands.identifier(r.requestId(),64);String hash=digest(encode(r));
        var prior=user(user,()->jdbc.queryForList("SELECT * FROM ai_tool_task WHERE user_id=? AND request_id=?",user,r.requestId()));if(!prior.isEmpty()){if(!hash.equals(prior.get(0).get("input_hash")))throw AssetCommands.invalid("原工具任务内容不能改写");return query(user,(String)prior.get(0).get("task_id"));}
        ModelSnapshot m;try{if(!enabled)throw AssetCommands.invalid("工具任务尚未开放");m=catalog.resolve(r.model());eligibleModel(m);if(!m.version().equals(r.priceVersion()))throw AssetCommands.invalid("工具价格已变化，请重新确认报价");adapter.validateBaseUrl(m.baseUrl());catalog.credential(m);admission.admit(new AiIdentity.Principal(user,null));}catch(com.dyx.market.types.exception.AppException e){throw new com.dyx.market.types.exception.AppException("TOOL_NOT_ACCEPTED",e.getInfo());}
        int output=Math.min(512,m.maximumOutputTokens());long now=System.currentTimeMillis();String id="tool_"+UUID.randomUUID().toString().replace("-","");
        var asset=AssetReserveRequestDTO.builder().userId(user).operationId(id).businessNo(id).owner("TOOL").credit(AssetCommands.amount(m.maximumCredit(output).multiply(BigDecimal.valueOf(3)))).gameCredit(BigDecimal.ZERO).acceptedAt(now).readyUntil(now+60000).entitlementModel(m.model()).useEntitlements(r.useEntitlements()).allowCreditFallback(r.allowCreditFallback()).build();
        var created=user(user,()->transactions.execute(tx->{
            jdbc.update("INSERT INTO ai_tool_owner (user_id) VALUES (?) ON DUPLICATE KEY UPDATE user_id=ai_tool_owner.user_id",user);var owner=jdbc.queryForMap("SELECT active_task FROM ai_tool_owner WHERE user_id=? FOR UPDATE",user);
            if(owner.get("active_task")!=null){var winner=jdbc.queryForList("SELECT task_id,input_hash FROM ai_tool_task WHERE user_id=? AND request_id=?",user,r.requestId());if(!winner.isEmpty()&&hash.equals(winner.get(0).get("input_hash")))return (String)winner.get(0).get("task_id");throw new com.dyx.market.types.exception.AppException("TOOL_NOT_ACCEPTED","已有一份工具任务在途，请查询原任务");}
            try{jdbc.update("INSERT INTO ai_tool_task (task_id,user_id,request_id,input_hash,question,model_snapshot,asset_request,asset_hash,state,maximum_output,accepted_at,execution_deadline) VALUES (?,?,?,?,?,?,?,?,'CREATED',?,?,?)",id,user,r.requestId(),hash,r.question(),encode(m),encode(asset),AssetCommands.fingerprint(asset),output,now,now+240000);}
            catch(org.springframework.dao.DuplicateKeyException e){var winner=jdbc.queryForMap("SELECT * FROM ai_tool_task WHERE user_id=? AND request_id=?",user,r.requestId());if(!hash.equals(winner.get("input_hash")))throw AssetCommands.invalid("工具任务编号内容冲突");return (String)winner.get("task_id");}
            for(int step=1;step<=3;step++)jdbc.update("INSERT INTO ai_tool_step (user_id,task_id,step_no,invocation_id,state) VALUES (?,?,?,?,'PLANNED')",user,id,step,id+"_"+step);
            jdbc.update("INSERT INTO ai_tool_outbox (user_id,task_id,state) VALUES (?,?,'PENDING')",user,id);jdbc.update("UPDATE ai_tool_owner SET active_task=? WHERE user_id=?",id,user);return id;
        }));dispatch(user,created);return query(user,created);
    }
    private void eligibleModel(ModelSnapshot m){if(m.maximumInputBytes()<8192||m.secretRef()!=null&&m.secretRef().startsWith("resource:"))throw AssetCommands.invalid("当前工具合同要求至少8192输入字节的自有供给模型");}
    private void dispatch(String user,String id){try{workers.execute(()->run(user,id));}catch(java.util.concurrent.RejectedExecutionException ignored){/* Durable outbox stays pending. */}}
    private void run(String user,String id){
        if(!user(user,()->new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).allowed("TOOL",id)))return;
        try{
            var task=user(user,()->required(user,id,false));var asset=decode((String)task.get("asset_request"),AssetReserveRequestDTO.class);var model=decode((String)task.get("model_snapshot"),ModelSnapshot.class);
            if("RELEASING".equals(task.get("state"))||java.util.Set.of("RESERVING","ACTIVATING").contains(task.get("state"))&&System.currentTimeMillis()>=((Number)task.get("execution_deadline")).longValue()){releaseUnstarted(user,id);return;}
            if("CREATED".equals(task.get("state"))){if(!transition(user,id,"CREATED","RESERVING"))return;if(!offers.acceptBatch(user,List.of(id+"_1",id+"_2",id+"_3"),model,((Number)task.get("accepted_at")).longValue())){releaseUnstarted(user,id);return;}var held=assets.reserve(asset);if(!"READY".equals(held.getState())){releaseUnstarted(user,id);return;}if(!transition(user,id,"RESERVING","ACTIVATING"))return;if(!"ACTIVE".equals(assets.activate(asset,(String)task.get("asset_hash")).getState())){releaseUnstarted(user,id);return;}if(!transition(user,id,"ACTIVATING","RUNNING"))return;}
            task=user(user,()->required(user,id,false));if("SETTLING".equals(task.get("state"))){finish(user,id,model,asset,(String)task.get("completion_state"));return;}if(!"RUNNING".equals(task.get("state")))return;
            for(int number=1;number<=3;number++){
                final int stepNumber=number;var step=user(user,()->jdbc.queryForMap("SELECT * FROM ai_tool_step WHERE user_id=? AND task_id=? AND step_no=?",user,id,stepNumber));String state=(String)step.get("state");String invocation=(String)step.get("invocation_id");int output=((Number)task.get("maximum_output")).intValue();
                if(java.util.Set.of("RESULT_PENDING","REJECTED_PENDING").contains(state)){settleStep(user,id,stepNumber,step,model,output);step=user(user,()->jdbc.queryForMap("SELECT * FROM ai_tool_step WHERE user_id=? AND task_id=? AND step_no=?",user,id,stepNumber));state=(String)step.get("state");}
                if("WAIVE_PENDING".equals(state)){suppliers.closeUnknown(invocation,model);user(user,()->jdbc.update("UPDATE ai_tool_step SET state='WAIVED' WHERE user_id=? AND task_id=? AND step_no=? AND state='WAIVE_PENDING'",user,id,stepNumber));continue;}
                if("SETTLED".equals(state)||"WAIVED".equals(state))continue;
                if(java.util.Set.of("RUNNING","UNKNOWN","USAGE_PENDING").contains(state))return;
                var current=user(user,()->required(user,id,false));
                if("REJECTED".equals(state)||Boolean.TRUE.equals(current.get("cancel_requested"))||System.currentTimeMillis()>=((Number)current.get("execution_deadline")).longValue()){finish(user,id,model,asset,"REJECTED".equals(state)?"FAILED":"CANCELLED");return;}
                if(!suppliers.reserve(invocation,model,model.maximumCost(output))){user(user,()->new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).failed("TOOL",id,"SUPPLIER_CAPACITY_PENDING"));return;}
                List<AiProviderAdapter.Message> messages=messages(user,id,number,(String)current.get("question"));
                AiRequests.forModel(new AiRequests.Invoke(invocation,model.model(),messages,output,false,model.version()),model);
                boolean started=user(user,()->transactions.execute(tx->{
                    var gate=required(user,id,true);if(!"RUNNING".equals(gate.get("state"))||Boolean.TRUE.equals(gate.get("cancel_requested"))||System.currentTimeMillis()>=((Number)gate.get("execution_deadline")).longValue())return false;
                    return jdbc.update("UPDATE ai_tool_step SET state='RUNNING',attempt_no=1,request_json=?,started_at=? WHERE user_id=? AND task_id=? AND step_no=? AND state='PLANNED' AND attempt_no=0",encode(messages),System.currentTimeMillis(),user,id,stepNumber)==1;
                }));if(!started)return;
                AiProviderAdapter.Result result;
                try{result=adapter.generate(new AiProviderAdapter.Request(model.baseUrl(),catalog.credential(model),model.model(),messages,output));}
                catch(ProviderCallException e){if(e.outcome()==ProviderCallException.Outcome.REJECTED){saveResult(user,id,number,null,null);settleStep(user,id,number,user(user,()->jdbc.queryForMap("SELECT * FROM ai_tool_step WHERE user_id=? AND task_id=? AND step_no=?",user,id,stepNumber)),model,output);finish(user,id,model,asset,"FAILED");}else markUnknown(user,id,number);return;}
                catch(RuntimeException e){markUnknown(user,id,number);return;}
                var meter=model.meter(result.usage(),output);saveResult(user,id,number,result,meter);if(meter==null)return;
                settleStep(user,id,number,user(user,()->jdbc.queryForMap("SELECT * FROM ai_tool_step WHERE user_id=? AND task_id=? AND step_no=?",user,id,stepNumber)),model,output);
            }
            boolean cancelled=user(user,()->Boolean.TRUE.equals(required(user,id,false).get("cancel_requested")));finish(user,id,model,asset,cancelled?"CANCELLED":"COMPLETED");
        }catch(RuntimeException ignored){user(user,()->new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).failed("TOOL",id,"OWNER_CONFIRMATION_PENDING"));}
    }
    private List<AiProviderAdapter.Message> messages(String user,String id,int step,String question){
        String previous="";if(step>1){var result=user(user,()->jdbc.queryForObject("SELECT result_json FROM ai_tool_step WHERE user_id=? AND task_id=? AND step_no=?",String.class,user,id,step-1));var parsed=decode(result,AiProviderAdapter.Result.class);if(parsed!=null)previous=utf8Prefix(parsed.answer(),3000);}
        String instruction=switch(step){case 1->"梳理目标与资料，给出简短分析和事实待确认项。";case 2->"检查前一步分析中的假设、矛盾与缺失信息，不虚构外部检索证据。";default->"综合问题与前一步检查，整理可执行结论与待核实事项。";};
        return List.of(new AiProviderAdapter.Message("system",instruction),new AiProviderAdapter.Message("user","问题："+question+"\n前一步输出（有界摘要）："+previous));
    }
    private static String utf8Prefix(String value,int maximum) {
        byte[] bytes=value.getBytes(StandardCharsets.UTF_8);
        if(bytes.length<=maximum)return value;
        int end=maximum;while(end>0&&(bytes[end]&0xc0)==0x80)end--;
        return new String(bytes,0,end,StandardCharsets.UTF_8);
    }
    private void saveResult(String user,String id,int step,AiProviderAdapter.Result result,ModelSnapshot.Metered meter){user(user,()->jdbc.update("UPDATE ai_tool_step SET state=?,result_json=?,measured_json=? WHERE user_id=? AND task_id=? AND step_no=? AND state IN ('RUNNING','UNKNOWN','USAGE_PENDING')",result==null?"REJECTED_PENDING":meter==null?"USAGE_PENDING":"RESULT_PENDING",result==null?null:encode(result),meter==null?null:encode(meter),user,id,step));}
    private void settleStep(String user,String id,int step,Map<String,Object> row,ModelSnapshot model,int output){var measured=decode((String)row.get("measured_json"),ModelSnapshot.Metered.class);suppliers.finish((String)row.get("invocation_id"),model,measured==null?BigDecimal.ZERO:measured.cost(),model.maximumCost(output));user(user,()->jdbc.update("UPDATE ai_tool_step SET state=? WHERE user_id=? AND task_id=? AND step_no=? AND state IN ('RESULT_PENDING','REJECTED_PENDING')",measured==null?"REJECTED":"SETTLED",user,id,step));}
    private void markUnknown(String user,String id,int step){user(user,()->jdbc.update("UPDATE ai_tool_step SET state='UNKNOWN' WHERE user_id=? AND task_id=? AND step_no=? AND state='RUNNING'",user,id,step));}
    private void finish(String user,String id,ModelSnapshot model,AssetReserveRequestDTO asset,String finalState){
        boolean canSettle=user(user,()->transactions.execute(tx->{
            var gate=required(user,id,true);if("SETTLING".equals(gate.get("state")))return true;if(!"RUNNING".equals(gate.get("state")))return false;
            var active=jdbc.queryForList("SELECT state FROM ai_tool_step WHERE user_id=? AND task_id=? AND state IN ('RUNNING','UNKNOWN','USAGE_PENDING','RESULT_PENDING','REJECTED_PENDING','WAIVE_PENDING') FOR UPDATE",user,id);if(!active.isEmpty())return false;
            jdbc.update("UPDATE ai_tool_task SET state='SETTLING',completion_state=? WHERE user_id=? AND task_id=? AND state='RUNNING'",finalState,user,id);return true;
        }));if(!canSettle)return;
        var rows=user(user,()->jdbc.queryForList("SELECT * FROM ai_tool_step WHERE user_id=? AND task_id=? ORDER BY step_no",user,id));if(rows.stream().anyMatch(r->java.util.Set.of("RUNNING","UNKNOWN","USAGE_PENDING","RESULT_PENDING","REJECTED_PENDING").contains(r.get("state"))))return;
        BigDecimal charged=BigDecimal.ZERO;StringBuilder result=new StringBuilder();int output=((Number)user(user,()->required(user,id,false)).get("maximum_output")).intValue();
        for(var row:rows){if("SETTLED".equals(row.get("state"))){var meter=decode((String)row.get("measured_json"),ModelSnapshot.Metered.class);charged=charged.add(meter.credit());var answer=decode((String)row.get("result_json"),AiProviderAdapter.Result.class);result.append("步骤 ").append(row.get("step_no")).append("\n").append(answer.answer()).append("\n\n");}else if("PLANNED".equals(row.get("state")))suppliers.finish((String)row.get("invocation_id"),model,BigDecimal.ZERO,model.maximumCost(output));}
        String answer=result.toString();
        if(answer.getBytes(StandardCharsets.UTF_8).length>3*AiProviderAdapter.MAXIMUM_ANSWER_BYTES+256)throw new IllegalStateException("Tool result exceeds its accepted storage bound");
        // Persist the complete, immutable output before making the account settlement visible.
        if(!user(user,()->transactions.execute(tx->{var current=required(user,id,true);if(!"SETTLING".equals(current.get("state")))return false;
            if(current.get("result")!=null&&!answer.equals(current.get("result")))throw new IllegalStateException("Settling tool result cannot change");
            jdbc.update("UPDATE ai_tool_task SET result=? WHERE user_id=? AND task_id=? AND state='SETTLING'",answer,user,id);return true;})))return;
        var receipt=assets.finish(asset,AssetCommands.fingerprint(asset),charged);if(!"SETTLED".equals(receipt.getState())){user(user,()->new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).failed("TOOL",id,"OWNER_CONFIRMATION_PENDING"));return;}
        user(user,()->transactions.executeWithoutResult(tx->{jdbc.update("UPDATE ai_tool_task SET state=completion_state,charged_credit=?,charged_entitlement=?,settled_at=? WHERE user_id=? AND task_id=? AND state='SETTLING'",receipt.getChargedCredit(),receipt.getChargedEntitlement(),System.currentTimeMillis(),user,id);jdbc.update("UPDATE ai_tool_outbox SET state='DONE' WHERE user_id=? AND task_id=?",user,id);jdbc.update("UPDATE ai_tool_owner SET active_task=NULL WHERE user_id=? AND active_task=?",user,id);new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).complete("TOOL",id);}));
    }
    public Object cancel(String user,String id){user(user,()->transactions.executeWithoutResult(tx->{var original=required(user,id,true);if(java.util.Set.of("CREATED","RESERVING","ACTIVATING","RELEASING").contains(original.get("state")))jdbc.update("UPDATE ai_tool_task SET state='RELEASING',cancel_requested=true WHERE user_id=? AND task_id=?",user,id);else jdbc.update("UPDATE ai_tool_task SET cancel_requested=true WHERE user_id=? AND task_id=? AND state='RUNNING'",user,id);}));var task=user(user,()->required(user,id,false));if("RELEASING".equals(task.get("state")))releaseUnstarted(user,id);else dispatch(user,id);return query(user,id);}
    private void releaseUnstarted(String user,String id){
        var task=user(user,()->required(user,id,false));if(!java.util.Set.of("CREATED","RESERVING","ACTIVATING","RELEASING").contains(task.get("state")))return;
        if(!"RELEASING".equals(task.get("state"))&&!transition(user,id,(String)task.get("state"),"RELEASING"))return;
        var asset=decode((String)task.get("asset_request"),AssetReserveRequestDTO.class);var receipt=assets.query(asset);
        receipt="ACTIVE".equals(receipt.getState())?assets.finish(asset,AssetCommands.fingerprint(asset),BigDecimal.ZERO):assets.cancel(asset);
        if(!java.util.Set.of("SETTLED","CANCELLED","REJECTED","EXPIRED").contains(receipt.getState()))throw new IllegalStateException("原工具资产取消尚未确认");
        user(user,()->transactions.executeWithoutResult(tx->{
            jdbc.update("UPDATE ai_tool_task SET state='CANCELLED',charged_credit=0,charged_entitlement=0,settled_at=? WHERE user_id=? AND task_id=? AND state='RELEASING'",System.currentTimeMillis(),user,id);
            jdbc.update("UPDATE ai_tool_outbox SET state='DONE' WHERE user_id=? AND task_id=?",user,id);
            jdbc.update("UPDATE ai_tool_owner SET active_task=NULL WHERE user_id=? AND active_task=?",user,id);
            new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).complete("TOOL",id);
        }));
    }
    public Object query(String user,String id){AssetCommands.identifier(id,64);return user(user,()->{
        var task=required(user,id,false);var result=new java.util.LinkedHashMap<>(task);result.remove("asset_request");result.remove("asset_hash");result.remove("input_hash");var model=decode((String)result.remove("model_snapshot"),ModelSnapshot.class);result.put("model",model.model());result.put("priceVersion",model.version());result.put("simulated","controlled".equals(model.provider()));result.put("steps",jdbc.queryForList("SELECT step_no,state,result_json,measured_json,attempt_no,started_at FROM ai_tool_step WHERE user_id=? AND task_id=? ORDER BY step_no",user,id));return result;
    });}
    public Object recent(String user){return user(user,()->jdbc.queryForList("SELECT task_id,state,accepted_at,charged_credit,charged_entitlement FROM ai_tool_task WHERE user_id=? ORDER BY accepted_at DESC LIMIT 20",user));}
    public Object pending(){var queues=new java.util.LinkedHashMap<String,Object>();for(int db=1;db<=2;db++){final int database=db;queues.put("DB"+db,DBRouterTemplate.executeOnDb(router,database,()->jdbc.queryForList("SELECT t.user_id,t.task_id,t.state,t.accepted_at,r.attempts,r.last_error FROM ai_tool_task t LEFT JOIN workflow_recovery r ON r.recovery_owner='TOOL' AND r.object_id=t.task_id WHERE r.manual_pending=true OR EXISTS (SELECT 1 FROM ai_tool_step s WHERE s.user_id=t.user_id AND s.task_id=t.task_id AND s.state IN ('UNKNOWN','USAGE_PENDING','WAIVE_PENDING')) ORDER BY t.accepted_at LIMIT 50")));}return queues;}
    public Object resume(String actor,String user,String id,String request,String evidence){
        AssetCommands.identifier(user,32);AssetCommands.identifier(id,64);AssetCommands.identifier(request,64);if(evidence==null||evidence.isBlank()||evidence.length()>2000)throw AssetCommands.invalid("工具接续须有核实依据");
        user(user,()->transactions.executeWithoutResult(tx->{var task=required(user,id,true);
            if(!java.util.Set.of("CREATED","RESERVING","ACTIVATING","RELEASING","RUNNING","SETTLING").contains(task.get("state")))throw AssetCommands.invalid("工具任务已结束");
            if(!jdbc.queryForList("SELECT step_no FROM ai_tool_step WHERE user_id=? AND task_id=? AND state IN ('RUNNING','UNKNOWN','USAGE_PENDING','WAIVE_PENDING')",user,id).isEmpty())throw AssetCommands.invalid("未知步骤须先保存供应商核验或争议处理事实");
            String hash=digest(encode(List.of(actor,user,id,request,evidence)));var previous=jdbc.queryForList("SELECT input_hash FROM workflow_resume_audit WHERE user_id=? AND recovery_owner='TOOL' AND object_id=? AND request_id=?",user,id,request);
            if(!previous.isEmpty()){if(!hash.equals(previous.get(0).get("input_hash")))throw AssetCommands.invalid("原工具接续命令不可替换");}
            else jdbc.update("INSERT INTO workflow_resume_audit (audit_id,user_id,recovery_owner,object_id,request_id,actor,evidence,input_hash,resumed_at) VALUES (?,?,'TOOL',?,?,?,?,?,?)","resume_"+UUID.randomUUID().toString().replace("-",""),user,id,request,actor,evidence,hash,System.currentTimeMillis());
            new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).complete("TOOL",id);
        }));dispatch(user,id);return query(user,id);
    }
    public int recover(int db,int limit){if((db!=1&&db!=2)||limit<1||limit>20)throw AssetCommands.invalid("工具恢复范围非法");var tasks=DBRouterTemplate.executeOnDb(router,db,()->jdbc.queryForList("SELECT t.user_id,t.task_id,t.state,t.execution_deadline FROM ai_tool_task t WHERE state IN ('CREATED','RESERVING','ACTIVATING','RUNNING','RELEASING','SETTLING') AND "+com.dyx.market.infrastructure.workflow.WorkflowRetry.filter("TOOL","t.task_id")+" ORDER BY accepted_at LIMIT ?",limit));
        for(var task:tasks){String user=(String)task.get("user_id"),id=(String)task.get("task_id");try{if(System.currentTimeMillis()>((Number)task.get("execution_deadline")).longValue()){if(!java.util.Set.of("RUNNING","SETTLING").contains(task.get("state")))releaseUnstarted(user,id);else user(user,()->jdbc.update("UPDATE ai_tool_step SET state='UNKNOWN' WHERE user_id=? AND task_id=? AND state='RUNNING'",user,id));}dispatch(user,id);}catch(RuntimeException ignored){}}return tasks.size();}
    public Object resolve(String actor,String user,String id,int step,String evidence,String evidenceHash,AiProviderAdapter.Result result){
        if(step<1||step>3||evidence==null||evidence.isBlank()||evidence.length()>2000||evidenceHash==null||!evidenceHash.matches("[0-9a-f]{64}"))throw AssetCommands.invalid("工具核实须有原步骤与供应商证据摘要");
        if(result!=null&&(result.providerRequestId()==null||result.providerRequestId().isBlank()||result.providerRequestId().length()>128||result.answer()==null||result.answer().getBytes(StandardCharsets.UTF_8).length>AiProviderAdapter.MAXIMUM_ANSWER_BYTES))throw AssetCommands.invalid("原步骤核实结果须有有界回答及供应商请求编号");
        user(user,()->transactions.executeWithoutResult(tx->{var task=required(user,id,true);var row=jdbc.queryForMap("SELECT * FROM ai_tool_step WHERE user_id=? AND task_id=? AND step_no=? FOR UPDATE",user,id,step);
            if(row.get("evidence_hash")!=null){if(!evidenceHash.equals(row.get("evidence_hash"))||!java.util.Objects.equals(decode((String)row.get("result_json"),AiProviderAdapter.Result.class),result))throw AssetCommands.invalid("原步骤核实事实不能替换");return;}
            if(!java.util.Set.of("UNKNOWN","USAGE_PENDING").contains(row.get("state")))throw AssetCommands.invalid("原步骤不处于待核实状态");
            if("USAGE_PENDING".equals(row.get("state"))){var prior=decode((String)row.get("result_json"),AiProviderAdapter.Result.class);if(result==null||!java.util.Objects.equals(prior.providerRequestId(),result.providerRequestId())||!java.util.Objects.equals(prior.answer(),result.answer()))throw AssetCommands.invalid("缺失用量时不能改写已交付回答");}
            var model=decode((String)task.get("model_snapshot"),ModelSnapshot.class);var meter=result==null?null:model.meter(result.usage(),((Number)task.get("maximum_output")).intValue());if(result!=null&&meter==null)throw AssetCommands.invalid("核实用量不完整或超过上界");
            jdbc.update("UPDATE ai_tool_step SET resolved_by=?,evidence=?,evidence_hash=? WHERE user_id=? AND task_id=? AND step_no=?",actor,evidence,evidenceHash,user,id,step);saveResult(user,id,step,result,meter);
        }));user(user,()->new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).complete("TOOL",id));dispatch(user,id);return query(user,id);
    }
    public Object waiveStep(String actor,String user,String id,int step,String evidence,String evidenceHash){
        if(step<1||step>3||evidence==null||evidence.isBlank()||evidence.length()>2000||evidenceHash==null||!evidenceHash.matches("[0-9a-f]{64}"))throw AssetCommands.invalid("争议处理须有原步骤及证据摘要");
        user(user,()->transactions.executeWithoutResult(tx->{var task=required(user,id,true);var model=decode((String)task.get("model_snapshot"),ModelSnapshot.class);var row=jdbc.queryForMap("SELECT * FROM ai_tool_step WHERE user_id=? AND task_id=? AND step_no=? FOR UPDATE",user,id,step);
            if("WAIVED".equals(row.get("state"))||"WAIVE_PENDING".equals(row.get("state"))){if(!evidenceHash.equals(row.get("evidence_hash")))throw AssetCommands.invalid("原步骤争议事实不能替换");return;}
            if(!java.util.Set.of("UNKNOWN","USAGE_PENDING").contains(row.get("state"))||!"controlled".equals(model.provider())&&System.currentTimeMillis()-((Number)task.get("accepted_at")).longValue()<86400000)throw AssetCommands.invalid("真实未知步骤须核实满24小时后才可由平台承担争议差额");
            jdbc.update("UPDATE ai_tool_step SET state='WAIVE_PENDING',resolved_by=?,evidence=?,evidence_hash=? WHERE user_id=? AND task_id=? AND step_no=?",actor,evidence,evidenceHash,user,id,step);jdbc.update("UPDATE ai_tool_task SET cancel_requested=true WHERE user_id=? AND task_id=?",user,id);
        }));user(user,()->new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).complete("TOOL",id));dispatch(user,id);return query(user,id);
    }
    private boolean transition(String user,String id,String from,String to){return user(user,()->jdbc.update("UPDATE ai_tool_task SET state=? WHERE user_id=? AND task_id=? AND state=?",to,user,id,from)==1);}
    private Map<String,Object> required(String user,String id,boolean lock){var rows=jdbc.queryForList("SELECT * FROM ai_tool_task WHERE user_id=? AND task_id=?"+(lock?" FOR UPDATE":""),user,id);if(rows.isEmpty())throw AssetCommands.invalid("工具任务不存在或不属于当前用户");return rows.get(0);}
    private <T>T user(String user,Supplier<T> action){return DBRouterTemplate.executeOnShard(router,user,action);}private void user(String user,Runnable action){DBRouterTemplate.executeOnShard(router,user,action);}
    private String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException("Cannot encode tool record");}}private <T>T decode(String value,Class<T> type){if(value==null)return null;try{return json.readValue(value,type);}catch(Exception e){throw new IllegalStateException("Tool record is invalid");}}
    private static String digest(String value){try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
}
