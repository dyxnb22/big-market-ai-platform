package com.dyx.market.chatbot.invocation;
import com.dyx.market.chatbot.provider.AiProviderAdapter;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
@RestController
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
@RequestMapping("/api/${app.config.api-version:v1}/ai/tools")
public class ToolTaskController {
    public record Resolution(String userId,String taskId,int step,String evidence,String evidenceHash,AiProviderAdapter.Result confirmedResult){}
    public record Resume(String userId,String taskId,String requestId,String evidence){}
    private final ToolTaskService service;private final AiIdentity identity;
    public ToolTaskController(ToolTaskService service,AiIdentity identity){this.service=service;this.identity=identity;}
    private String user(String token){var p=identity.authenticate(token,"ai:invoke",null,false);if(p.key()!=null)throw AssetCommands.invalid("当前工具合同仅向登录用户开放");return p.userId();}
    @GetMapping("/quote")public Response<?> quote(@RequestHeader("Authorization")String token,@RequestParam String model){return ApiResponses.execute(()->{user(token);return service.quote(model);});}
    @PostMapping public Response<?> start(@RequestHeader("Authorization")String token,@RequestBody ToolTaskService.Start r){return ApiResponses.ok(service.start(user(token),r));}
    @ExceptionHandler(AiAdmissionGuard.Denied.class) public org.springframework.http.ResponseEntity<?> denied(AiAdmissionGuard.Denied e){return org.springframework.http.ResponseEntity.status(e.status()).header("Retry-After",Integer.toString(e.retryAfter())).body(ApiResponses.of("AI_RATE_LIMIT",e.getMessage(),null));}
    @GetMapping public Response<?> recent(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->service.recent(user(token)));}
    @GetMapping("/{id}")public Response<?> query(@RequestHeader("Authorization")String token,@PathVariable String id){return ApiResponses.execute(()->service.query(user(token),id));}
    @PostMapping("/{id}/cancel")public Response<?> cancel(@RequestHeader("Authorization")String token,@PathVariable String id){return ApiResponses.execute(()->service.cancel(user(token),id));}
    @PostMapping("/operations/resolve")public Response<?> resolve(@RequestHeader("Authorization")String token,@RequestBody Resolution r){return ApiResponses.execute(()->service.resolve(identity.operations(token),r.userId(),r.taskId(),r.step(),r.evidence(),r.evidenceHash(),r.confirmedResult()));}
    @GetMapping("/operations/pending")public Response<?> pending(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->{identity.operations(token);return service.pending();});}
    @PostMapping("/operations/resume")public Response<?> resume(@RequestHeader("Authorization")String token,@RequestBody Resume r){return ApiResponses.execute(()->service.resume(identity.operations(token),r.userId(),r.taskId(),r.requestId(),r.evidence()));}
    @PostMapping("/operations/waive-step")public Response<?> waive(@RequestHeader("Authorization")String token,@RequestBody Resolution r){return ApiResponses.execute(()->service.waiveStep(identity.operations(token),r.userId(),r.taskId(),r.step(),r.evidence(),r.evidenceHash()));}
}
