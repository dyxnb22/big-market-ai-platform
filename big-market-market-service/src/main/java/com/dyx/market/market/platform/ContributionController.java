package com.dyx.market.market.platform;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
@RequestMapping("/api/${app.config.api-version:v1}/platform/contributions")
public class ContributionController {
    private final PlatformStore store;private final ContributionService contributions;
    public ContributionController(PlatformStore store,ContributionService contributions){this.store=store;this.contributions=contributions;}
    @GetMapping public Response<?> mine(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->contributions.mine(store.actor(token,"USER").userId()));}
    @PostMapping public Response<?> submit(@RequestHeader("Authorization")String token,@RequestBody ContributionService.Submission input){return ApiResponses.execute(()->contributions.submit(store.actor(token,"USER").userId(),input));}
    @GetMapping("/showcase") public Response<?> showcase(){return ApiResponses.execute(contributions::showcase);}
    @GetMapping("/themes") public Response<?> themes(){return ApiResponses.execute(contributions::themes);}
    @GetMapping("/reuse") public Response<?> myReuse(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->contributions.myReuse(store.actor(token,"USER").userId()));}
    @PostMapping("/{id}/reuse") public Response<?> submitReuse(@RequestHeader("Authorization")String token,@PathVariable String id,@RequestBody ContributionService.ReuseSubmission r){return ApiResponses.execute(()->contributions.submitReuse(store.actor(token,"USER").userId(),id,r));}
    @GetMapping("/reuse/review") public Response<?> pendingReuse(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->{store.actor(token,"REVIEWER","OPERATOR","ADMIN");return contributions.pendingReuse();});}
    @PostMapping("/reuse/{id}/review") public Response<?> reviewReuse(@RequestHeader("Authorization")String token,@PathVariable String id,@RequestBody ContributionService.Review r){return ApiResponses.execute(()->contributions.reviewReuse(store.actor(token,"REVIEWER","OPERATOR","ADMIN").userId(),id,r));}
    @GetMapping("/review") public Response<?> pending(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->{store.actor(token,"REVIEWER","OPERATOR","ADMIN");return contributions.pending();});}
    @PostMapping("/{id}/review") public Response<?> review(@RequestHeader("Authorization")String token,@PathVariable String id,@RequestBody ContributionService.Review input){return ApiResponses.execute(()->contributions.review(store.actor(token,"REVIEWER","OPERATOR","ADMIN").userId(),id,input));}
    @PutMapping("/{id}/consent") public Response<?> consent(@RequestHeader("Authorization")String token,@PathVariable String id,@RequestBody Map<String,Boolean> input){return ApiResponses.execute(()->{contributions.consent(store.actor(token,"USER").userId(),id,Boolean.TRUE.equals(input.get("publicConsent")));return Map.of("updated",true);});}
}
