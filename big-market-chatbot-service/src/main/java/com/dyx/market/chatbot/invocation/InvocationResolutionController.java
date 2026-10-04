package com.dyx.market.chatbot.invocation;
import com.dyx.market.chatbot.provider.AiProviderAdapter;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
@RestController
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
@RequestMapping("/api/${app.config.api-version:v1}/ai/operations/invocations")
public class InvocationResolutionController {
    public record Resolution(String userId,String invocationId,String resolutionId,String evidence,String evidenceHash,AiProviderAdapter.Result confirmedResult){}
    public record Resume(String userId,String invocationId,String requestId,String evidence){}
    @PostMapping("/resume")public Response<?> resume(@RequestHeader("Authorization")String token,@RequestBody Resume r){return ApiResponses.execute(()->{
        String actor=identity.operations(token);if(r==null||r.evidence()==null||r.evidence().isBlank()||r.evidence().length()>2000)throw AssetCommands.invalid("接续结算须有核实依据");AssetCommands.identifier(r.userId(),32);AssetCommands.identifier(r.invocationId(),64);AssetCommands.identifier(r.requestId(),64);return AiInvocationController.view(service.resumeSettlement(actor,r.userId(),r.invocationId(),r.requestId(),r.evidence()));
    });}
    @PostMapping("/waive")public Response<?> waive(@RequestHeader("Authorization")String token,@RequestBody Resolution r){return ApiResponses.execute(()->{
        String actor=identity.operations(token);if(r==null||r.confirmedResult()!=null||r.evidence()==null||r.evidence().isBlank()||r.evidence().length()>2000||r.evidenceHash()==null||!r.evidenceHash().matches("[0-9a-f]{64}"))throw AssetCommands.invalid("争议处理须记录无法核实的证据，不能把估价当确认结果");
        AssetCommands.identifier(r.userId(),32);AssetCommands.identifier(r.invocationId(),64);AssetCommands.identifier(r.resolutionId(),64);return AiInvocationController.view(service.waive(r.userId(),r.invocationId(),r.resolutionId(),actor,r.evidence(),r.evidenceHash()));
    });}
    private final AiIdentity identity;private final SharedInvocationService service;private final InvocationRepository repository;
    public InvocationResolutionController(AiIdentity identity,SharedInvocationService service,InvocationRepository repository){this.identity=identity;this.service=service;this.repository=repository;}
    @GetMapping("/pending")public Response<?> pending(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->{identity.operations(token);return java.util.Map.of("DB1",repository.manualQueue(1,50).stream().map(this::operatorView).toList(),"DB2",repository.manualQueue(2,50).stream().map(this::operatorView).toList());});}
    private java.util.Map<String,Object> operatorView(InvocationRepository.Invocation i){var result=AiInvocationController.view(i);result.put("userId",i.user());return result;}
    @PostMapping("/resolve")public Response<?> resolve(@RequestHeader("Authorization")String token,@RequestBody Resolution r){return ApiResponses.execute(()->{
        String actor=identity.operations(token);if(r==null)throw AssetCommands.invalid("核实命令不能为空");AssetCommands.identifier(r.userId(),32);AssetCommands.identifier(r.invocationId(),64);AssetCommands.identifier(r.resolutionId(),64);
        if(r.evidence()==null||r.evidence().isBlank()||r.evidence().length()>2000||r.evidenceHash()==null||!r.evidenceHash().matches("[0-9a-f]{64}"))throw AssetCommands.invalid("需要供应商查询证据或拒绝证明及证据 SHA-256");
        if(r.confirmedResult()!=null&&(r.confirmedResult().providerRequestId()==null||r.confirmedResult().providerRequestId().isBlank()||r.confirmedResult().answer()==null||r.confirmedResult().answer().isBlank()||r.confirmedResult().answer().length()>262144))throw AssetCommands.invalid("核实结果缺少原供应商编号、回答或超出上界");
        return AiInvocationController.view(service.resolve(r.userId(),r.invocationId(),r.resolutionId(),actor,r.evidence(),r.evidenceHash(),r.confirmedResult()));
    });}
}
