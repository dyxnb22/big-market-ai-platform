package com.dyx.market.market.reward;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import com.dyx.market.trigger.support.AuthenticatedUserSupport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
@RequestMapping("/api/${app.config.api-version:v1}/rewards/model-first-use")
public class ModelFirstUseController {
    private final TaskProgressRepository progress;private final RewardRepository claims;private final RewardApplicationService delivery;private final AuthenticatedUserSupport users;
    @Value("${rewards.enabled:false}") private boolean enabled;
    public ModelFirstUseController(TaskProgressRepository progress,RewardRepository claims,RewardApplicationService delivery,AuthenticatedUserSupport users){this.progress=progress;this.claims=claims;this.delivery=delivery;this.users=users;}
    @GetMapping public Response<?> status(){return ApiResponses.execute(()->view(users.requireUserId()));}
    @PostMapping("/claim") public Response<?> claim(){return ApiResponses.execute(()->{
        String user=users.requireUserId();RewardClaim original=claims.eligibility(user,"first_model_use","global","lifetime");
        if(original==null) {
            var fact=progress.firstPaidModelUse(user);var rule=claims.rule("first_model_use");
            if(!enabled||fact==null||rule==null)throw com.dyx.market.trigger.api.support.AssetCommands.invalid("首用任务未达成或领取尚未开放");
            original=claims.createEligibility(user,"first_model_use","global","lifetime",fact.sourceOrderId(),rule);
        }
        delivery.progress(original);return view(user);
    });}
    private Map<String,Object> view(String user){var fact=progress.firstPaidModelUse(user);var claim=claims.eligibility(user,"first_model_use","global","lifetime");var rule=claims.rule("first_model_use");
        Map<String,Object> result=new LinkedHashMap<>();result.put("eligible",fact!=null);result.put("enabled",enabled&&rule!=null);result.put("sourceInvocation",fact==null?null:fact.sourceOrderId());result.put("rewardCredit",rule==null?null:rule.amount());result.put("claim",claim);return result;}
}
