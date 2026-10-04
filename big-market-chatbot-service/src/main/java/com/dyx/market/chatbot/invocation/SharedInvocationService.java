package com.dyx.market.chatbot.invocation;

import com.dyx.market.chatbot.invocation.InvocationRepository.Invocation;
import com.dyx.market.chatbot.provider.AiProviderAdapter;
import com.dyx.market.chatbot.provider.ProviderCallException;
import com.dyx.market.trigger.api.dto.AssetReserveRequestDTO;
import com.dyx.market.trigger.api.dto.AssetReceiptDTO;
import com.dyx.market.trigger.api.support.AssetCommands;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;

@Service
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
public class SharedInvocationService {
    private final InvocationRepository repository;private final ModelCatalog catalog;private final AssetClient assets;
    private final SupplierBudget suppliers;private final AiProviderAdapter adapter;private final AiAdmissionGuard admission;
    private final ObjectMapper json;private final ThreadPoolExecutor workers;private final FeedbackGateway feedback;private final ModelOffers offers;
    @Value("${chatbot.invocations.enabled:false}") private boolean enabled;
    @org.apache.dubbo.config.annotation.DubboReference(version="1.0",check=false,retries=0,timeout=5000)
    private com.dyx.market.trigger.api.IMarketTaskProgressService taskProgress;
    public SharedInvocationService(InvocationRepository repository,ModelCatalog catalog,AssetClient assets,SupplierBudget suppliers,
        AiProviderAdapter adapter,AiAdmissionGuard admission,ObjectMapper json,@Qualifier("aiInvocationWorkers") ThreadPoolExecutor workers,FeedbackGateway feedback,ModelOffers offers) {
        this.repository=repository;this.catalog=catalog;this.assets=assets;this.suppliers=suppliers;this.adapter=adapter;
        this.admission=admission;this.json=json;this.workers=workers;this.feedback=feedback;this.offers=offers;
    }
    public Invocation invoke(AiIdentity.Principal principal,AiRequests.Invoke request) {
        String hash;
        try {hash=AiRequests.fingerprint(request,json);}
        catch(com.dyx.market.types.exception.AppException e) {
            if(request!=null&&request.requestId()!=null&&request.requestId().matches("[A-Za-z0-9:_-]{1,64}")) {
                String invalidHash=AiRequests.contentHash(request,json);
                Invocation accepted=repository.rejectOrFind(principal.userId(),request.requestId(),invalidHash,e.getInfo());
                if(accepted!=null)return checked(accepted,principal,invalidHash);
            }
            throw new com.dyx.market.types.exception.AppException("AI_NOT_ACCEPTED",e.getInfo());
        }
        Invocation original=repository.findRequest(principal.userId(),request.requestId());
        if(original!=null)return checked(original,principal,hash);
        ModelSnapshot model;
        try{
            if(!enabled)throw AssetCommands.invalid("模型调用入口尚未开放");
            model=catalog.resolve(request.model());AiRequests.forModel(request,model);
            adapter.validateBaseUrl(model.baseUrl());catalog.credential(model);admission.admit(principal);
        }catch(RuntimeException e){
            String reason=e instanceof com.dyx.market.types.exception.AppException app?app.getInfo():e instanceof AiAdmissionGuard.Denied?e.getMessage():"模型入口暂不可用，请重新确认报价";
            Invocation accepted=repository.rejectOrFind(principal.userId(),request.requestId(),hash,reason);
            if(accepted!=null)return checked(accepted,principal,hash);
            if(e instanceof AiAdmissionGuard.Denied denied)throw denied;
            throw new com.dyx.market.types.exception.AppException("AI_NOT_ACCEPTED",reason);
        }
        long now=System.currentTimeMillis();String id="ai_"+UUID.randomUUID().toString().replace("-","");
        var key=principal.key();
        AssetReserveRequestDTO asset=AssetReserveRequestDTO.builder().userId(principal.userId()).operationId(id).businessNo(id)
            .owner("AI").credit(model.maximumCredit(request.maximumOutputTokens())).gameCredit(BigDecimal.ZERO)
            .entitlementModel(request.model()).useEntitlements(request.useEntitlements()).allowCreditFallback(request.allowCreditFallback())
            .acceptedAt(now).readyUntil(now+60000).keyId(key==null?null:key.getKeyId()).keyVersion(key==null?0:key.getVersion())
            .keySingleLimit(key==null?null:key.getSingleLimit()).keyDailyLimit(key==null?null:key.getDailyLimit()).keyTotalLimit(key==null?null:key.getTotalLimit()).build();
        Invocation created=repository.createOrFind(new Invocation(id,principal.userId(),request.requestId(),hash,key==null?null:key.getKeyId(),"CREATED",
            request,model,asset,AssetCommands.fingerprint(asset),null,null,null,now,now+120000,0));
        checked(created,principal,hash);
        if(!id.equals(created.id()))return created;
        if(request.stream()) {
            try{workers.execute(()->process(created));}catch(java.util.concurrent.RejectedExecutionException e){releaseUnstarted(created);}
        }else process(created);
        return repository.find(principal.userId(),created.id());
    }
    private void process(Invocation i) {
        if(!repository.move(i,"CREATED","RESERVING"))return;
        try {
            if(!offers.accept(i.user(),i.id(),i.model(),i.acceptedAt())){releaseUnstarted(i);return;}
            AssetReceiptDTO held=assets.reserve(i.asset());
            if(!"READY".equals(held.getState())){releaseUnstarted(i);return;}
            if(!feedback.reserve(i)){releaseUnstarted(i);return;}
            if(!suppliers.reserve(i.id(),i.model(),i.model().maximumCost(i.request().maximumOutputTokens()))){releaseUnstarted(i);return;}
            if(!repository.move(i,"RESERVING","READY"))return;
            if(!repository.move(i,"READY","ACTIVATING"))return;
            AssetReceiptDTO active=assets.activate(i.asset(),i.assetHash());
            if(!"ACTIVE".equals(active.getState())){releaseUnstarted(i);return;}
            if(!repository.move(i,"ACTIVATING","ARMED"))return;
            // The single CAS and attempt row precede every possible supplier side effect.
            if(!repository.beginAttempt(i))return;
            AiProviderAdapter.Result result;
            try {
                AiProviderAdapter.Request call=new AiProviderAdapter.Request(i.model().baseUrl(),catalog.credential(i.model()),i.model().model(),i.request().messages(),i.request().maximumOutputTokens());
                AtomicLong sequence=new AtomicLong();
                result=i.request().stream()?adapter.stream(call,delta->repository.chunk(i,sequence.incrementAndGet(),delta)):adapter.generate(call);
            }catch(ProviderCallException e) {
                if(e.outcome()==ProviderCallException.Outcome.REJECTED){repository.result(i,null,null,"SUPPLIER_REJECTED");settle(repository.find(i.user(),i.id()));}
                else repository.unknown(i);
                return;
            }catch(Exception e){repository.unknown(i);return;}
            ModelSnapshot.Metered measured=i.model().meter(result.usage(),i.request().maximumOutputTokens());
            repository.result(i,result,measured,measured==null?"USAGE_UNCONFIRMED":null);
            if(measured!=null)settle(repository.find(i.user(),i.id()));
        }catch(Exception e){
            // RPC response loss leaves the accepted intent recoverable under its original hash.
            // Neither provider retries nor a fresh asset operation are created here.
        }
    }
    public int recover(int database,int limit) {
        if((database!=1&&database!=2)||limit<1||limit>100)throw AssetCommands.invalid("调用恢复范围非法");
        int count=0;
        for(Invocation i:repository.recoverable(database,limit)) {
            try {
                if("RUNNING".equals(i.state()))repository.unknown(i);
                else if("RESULT_PENDING".equals(i.state())||"REJECTED_PENDING".equals(i.state())||"WAIVE_PENDING".equals(i.state()))settle(i);
                else releaseUnstarted(i);
                if(java.util.Set.of("CREATED","RESERVING","READY","ACTIVATING","ARMED","RELEASING","RESULT_PENDING","REJECTED_PENDING","WAIVE_PENDING").contains(repository.find(i.user(),i.id()).state()))repository.recoveryFailure(i);
                count++;
            }catch(Exception e){repository.recoveryFailure(i);}
        }
        for(Invocation i:repository.settledForFacts(database,limit)) {
            try {
                if(!"deepseek".equals(i.model().provider())||i.measured()==null||assets.query(i.asset()).getChargedCredit().signum()<=0){repository.factDispatched(i);continue;}
                var event=com.dyx.market.trigger.api.dto.TaskProgressEventDTO.builder().eventId("ai_"+i.id()).eventType("AI_CALL_SETTLED")
                    .userId(i.user()).orderId(i.id()).activityId(0L).occurredAt(i.settledAt()).resultVersion(1).build();
                var result=taskProgress.accept(event);
                if(result!=null&&"0000".equals(result.getCode())&&result.getData()!=null)repository.factDispatched(i);
                else repository.factFailure(i);
            }catch(Exception ignored){repository.factFailure(i);}
        }
        return count;
    }
    private void releaseUnstarted(Invocation i) {
        Invocation current=repository.find(i.user(),i.id());
        if(!"RELEASING".equals(current.state())) {
            if(!java.util.Set.of("CREATED","RESERVING","READY","ACTIVATING","ARMED").contains(current.state())
                    ||!repository.move(i,current.state(),"RELEASING"))return;
        }
        AssetReceiptDTO receipt=assets.query(i.asset());
        if("ACTIVE".equals(receipt.getState()))receipt=assets.finish(i.asset(),i.assetHash(),BigDecimal.ZERO);
        else receipt=assets.cancel(i.asset());
        if(!java.util.Set.of("SETTLED","CANCELLED","EXPIRED","REJECTED").contains(receipt.getState()))return;
        suppliers.finish(i.id(),i.model(),BigDecimal.ZERO,i.model().maximumCost(i.request().maximumOutputTokens()));feedback.cancel(i);repository.settled(i,false);
    }
    private void settle(Invocation i) {
        if("WAIVE_PENDING".equals(i.state())){
            if(!"SETTLED".equals(assets.finish(i.asset(),i.assetHash(),BigDecimal.ZERO).getState()))return;
            suppliers.closeUnknown(i.id(),i.model());feedback.cancel(i);repository.waived(i);return;
        }
        boolean success="RESULT_PENDING".equals(i.state());
        if(!success&&!"REJECTED_PENDING".equals(i.state()))return;
        BigDecimal p=success?i.measured().credit():BigDecimal.ZERO,cost=success?i.measured().cost():BigDecimal.ZERO;
        AssetReceiptDTO receipt=assets.finish(i.asset(),i.assetHash(),p);
        if(!"SETTLED".equals(receipt.getState()))return;
        suppliers.finish(i.id(),i.model(),cost,i.model().maximumCost(i.request().maximumOutputTokens()));repository.settled(i,success);feedback.finish(i);
    }
    public Invocation query(AiIdentity.Principal principal,String id) {
        AssetCommands.identifier(id,64);Invocation i=repository.find(principal.userId(),id);
        if(i==null)throw AssetCommands.invalid("调用账单不存在或不属于当前账户");
        if(principal.key()!=null&&(!principal.key().getKeyId().equals(i.keyId())||!principal.key().getModels().contains(i.request().model())))throw AssetCommands.invalid("Key 不允许读取这笔调用");
        return i;
    }
    public Invocation resolve(String user,String id,String resolution,String actor,String evidence,String evidenceHash,AiProviderAdapter.Result result){
        Invocation original=repository.resolve(user,id,resolution,actor,evidence,evidenceHash,result);repository.resume(user,id);settle(original);return repository.find(user,id);
    }
    public Invocation waive(String user,String id,String resolution,String actor,String evidence,String evidenceHash){var original=repository.waive(user,id,resolution,actor,evidence,evidenceHash);settle(original);return repository.find(user,id);}
    public Invocation resumeSettlement(String actor,String user,String id,String request,String evidence){var original=repository.resumeSettlement(actor,user,id,request,evidence);if("RELEASING".equals(original.state()))releaseUnstarted(original);else settle(original);return repository.find(user,id);}
    private static Invocation checked(Invocation i,AiIdentity.Principal principal,String hash) {
        if(!hash.equals(i.requestHash())||!Objects.equals(i.keyId(),principal.key()==null?null:principal.key().getKeyId()))
            throw AssetCommands.invalid("相同请求编号不能替换原内容或 Key 归属");
        return i;
    }
}
