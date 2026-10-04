package com.dyx.market.chatbot.invocation;

import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
@RequestMapping("/api/${app.config.api-version:v1}/ai")
public class AiInvocationController {
    private final SharedInvocationService service;private final AiIdentity identity;private final InvocationRepository repository;private final ModelCatalog catalog;private final AssetClient assets;
    public AiInvocationController(SharedInvocationService service,AiIdentity identity,InvocationRepository repository,ModelCatalog catalog,AssetClient assets){this.service=service;this.identity=identity;this.repository=repository;this.catalog=catalog;this.assets=assets;}
    @GetMapping("/models") public Response<List<Map<String,Object>>> models(){return ApiResponses.ok(catalog.list().stream().map(m->{
        Map<String,Object> info=new LinkedHashMap<>();info.put("model",m.model());info.put("version",m.version());info.put("billingMode",m.billingMode());info.put("fixedCredit",m.fixedCredit());
        info.put("inputCreditPerMillion",m.inputCredit());info.put("outputCreditPerMillion",m.outputCredit());info.put("cacheReadCreditPerMillion",m.cacheReadCredit());
        info.put("maximumInputBytes",m.maximumInputBytes());info.put("maximumOutputTokens",m.maximumOutputTokens());info.put("supportsStream",m.supportsStream());info.put("supportsUsage",m.supportsUsage());info.put("provider",m.provider());info.put("simulated","controlled".equals(m.provider()));info.put("available",catalog.available(m));info.put("toolEligible",m.maximumInputBytes()>=8192&&(m.secretRef()==null||!m.secretRef().startsWith("resource:")));info.put("missingUsagePolicy",m.missingUsagePolicy());return info;}).toList());}
    @PostMapping({"/web/invocations","/invocations"}) public Response<Map<String,Object>> invoke(@RequestHeader("Authorization") String token,@RequestBody AiRequests.Invoke request,jakarta.servlet.http.HttpServletRequest http){
        var principal=identity.authenticate(token,"ai:invoke",request==null?null:request.model(),!http.getRequestURI().contains("/web/"));
        return ApiResponses.ok(receiptView(service.invoke(principal,request)));
    }
    @GetMapping("/quote") public Response<?> quote(@RequestParam String model,@RequestParam int output){
        ModelSnapshot m=catalog.resolve(model);if(output<1||output>m.maximumOutputTokens())throw com.dyx.market.trigger.api.support.AssetCommands.invalid("输出上限非法");
        return ApiResponses.ok(Map.of("model",m.model(),"priceVersion",m.version(),"maximumCredit",m.maximumCredit(output),"maximumInputBytes",m.maximumInputBytes()));
    }
    @GetMapping("/requests/{requestId}") public Response<?> original(@RequestHeader("Authorization") String token,@PathVariable String requestId){
        var p=identity.authenticate(token,"ai:read",null,false);com.dyx.market.trigger.api.support.AssetCommands.identifier(requestId,64);
        var i=repository.findRequest(p.userId(),requestId);
        if(i==null)throw new com.dyx.market.types.exception.AppException("AI_REQUEST_NOT_FOUND","原请求尚未查到，可沿同一编号重提原内容");
        return ApiResponses.ok(receiptView(service.query(p,i.id())));
    }
    @GetMapping("/invocations/{id}") public Response<Map<String,Object>> bill(@RequestHeader("Authorization") String token,@PathVariable String id){return ApiResponses.ok(receiptView(service.query(identity.authenticate(token,"ai:read",null,false),id)));}
    @GetMapping("/invocations") public Response<List<Map<String,Object>>> bills(@RequestHeader("Authorization") String token,@RequestParam(defaultValue="9223372036854775807") long before,@RequestParam(defaultValue="20") int limit){
        if(limit<1||limit>100||before<1)throw com.dyx.market.trigger.api.support.AssetCommands.invalid("账单查询范围非法");
        var p=identity.authenticate(token,"ai:read",null,false);
        return ApiResponses.ok(repository.list(p.userId(),p.key()==null?null:p.key().getKeyId(),before,limit).stream()
            .filter(i->p.key()==null||p.key().getModels().contains(i.request().model())).map(this::receiptView).toList());
    }
    @GetMapping("/balance") public Response<?> balance(@RequestHeader("Authorization") String token){var p=identity.authenticate(token,"ai:read",null,false);return ApiResponses.ok(assets.balance(p.userId()));}
    @GetMapping("/keys/{keyId}/usage")public Response<?> keyUsage(@RequestHeader("Authorization")String token,@PathVariable String keyId){return ApiResponses.execute(()->{var p=identity.authenticate(token,"ai:read",null,false);if(p.key()!=null&&!keyId.equals(p.key().getKeyId()))throw com.dyx.market.trigger.api.support.AssetCommands.invalid("Key 只能查询本 Key 的窗口");return assets.keyUsage(p.userId(),keyId);});}
    static Map<String,Object> view(InvocationRepository.Invocation i){Map<String,Object> v=new LinkedHashMap<>();
        v.put("invocationId",i.id());v.put("requestId",i.requestId());v.put("state",i.state());v.put("model",i.model().model());v.put("priceVersion",i.model().version());
        v.put("maximumCredit",i.asset().getCredit());v.put("billingValue",i.measured()==null?null:i.measured().credit());v.put("chargedCredit",java.util.Set.of("REJECTED","WAIVED").contains(i.state())?java.math.BigDecimal.ZERO:!i.asset().isUseEntitlements()&&"SETTLED".equals(i.state())&&i.measured()!=null?i.measured().credit():null);v.put("usage",i.result()==null?null:i.result().usage());v.put("provider",i.model().provider());v.put("simulated","controlled".equals(i.model().provider()));v.put("missingUsagePolicy","EVIDENCE_THEN_PLATFORM_WAIVER_AFTER_24H");
        v.put("answer",i.result()==null?null:i.result().answer());v.put("error",i.error());v.put("acceptedAt",i.acceptedAt());v.put("settledAt",i.settledAt());return v;}
    private Map<String,Object> receiptView(InvocationRepository.Invocation i){var result=view(i);if(java.util.Set.of("SETTLED","REJECTED","WAIVED").contains(i.state())){var receipt=assets.query(i.asset());if("SETTLED".equals(receipt.getState())){result.put("chargedCredit",receipt.getChargedCredit());result.put("chargedEntitlement",receipt.getChargedEntitlement());}}return result;}
    @ExceptionHandler(AiAdmissionGuard.Denied.class) public ResponseEntity<?> denied(AiAdmissionGuard.Denied e){return ResponseEntity.status(e.status()).header("Retry-After",Integer.toString(e.retryAfter())).body(ApiResponses.of("AI_RATE_LIMIT",e.getMessage(),null));}
}
