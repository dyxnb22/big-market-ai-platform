package com.dyx.market.market.platform;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
@RequestMapping("/api/${app.config.api-version:v1}/platform/resources")
public class ResourceController {
    private final PlatformStore store;private final ResourceService resources;private final ResourceFeedbackLimits limits;
    public ResourceController(PlatformStore store,ResourceService resources,ResourceFeedbackLimits limits){this.store=store;this.resources=resources;this.limits=limits;}
    @GetMapping public Response<?> mine(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->resources.mine(store.actor(token,"USER").userId()));}
    @PostMapping public Response<?> submit(@RequestHeader("Authorization")String token,@RequestBody ResourceService.Submit input){return ApiResponses.execute(()->resources.submit(store.actor(token,"USER").userId(),input));}
    @GetMapping("/review") public Response<?> pending(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->{store.actor(token,"OPERATOR","ADMIN");return resources.pending();});}
    @GetMapping("/limits") public Response<?> limits(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->{store.actor(token,"OPERATOR","ADMIN");return limits.list();});}
    @PostMapping("/limits") public Response<?> publishLimits(@RequestHeader("Authorization")String token,@RequestBody ResourceFeedbackLimits.Publication input){return ApiResponses.execute(()->limits.publish(store.actor(token,"OPERATOR","ADMIN").userId(),input));}
    @PostMapping("/{id}/review") public Response<?> review(@RequestHeader("Authorization")String token,@PathVariable String id,@RequestBody ResourceService.Review input){return ApiResponses.execute(()->resources.review(store.actor(token,"OPERATOR","ADMIN").userId(),id,input));}
    @PostMapping("/{id}/pause") public Response<?> pause(@RequestHeader("Authorization")String token,@PathVariable String id,@RequestBody Map<String,String> input){return ApiResponses.execute(()->{resources.pause(store.actor(token,"OPERATOR","ADMIN").userId(),id,input.get("evidence"));return Map.of("paused",true);});}
}
