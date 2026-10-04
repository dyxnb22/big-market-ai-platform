package com.dyx.market.market.platform;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
@RestController
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
@RequestMapping("/api/${app.config.api-version:v1}/platform/support")
public class SupportController {
    private final PlatformStore store;private final SupportService service;private final EntitlementGateway account;
    public SupportController(PlatformStore store,SupportService service,EntitlementGateway account){this.store=store;this.service=service;this.account=account;}
    @GetMapping("/products")public Response<?> products(){return ApiResponses.execute(service::products);}
    @PostMapping("/products/redeem")public Response<?> redeem(@RequestHeader("Authorization")String token,@RequestBody SupportService.Exchange r){return ApiResponses.execute(()->service.redeem(store.actor(token,"USER").userId(),r));}
    @GetMapping("/entitlements")public Response<?> batches(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->account.batches(store.actor(token,"USER").userId()));}
    @PostMapping("/applications")public Response<?> apply(@RequestHeader("Authorization")String token,@RequestBody SupportService.Application r){return ApiResponses.execute(()->service.apply(store.actor(token,"USER").userId(),r));}
    @GetMapping public Response<?> mine(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->service.mine(store.actor(token,"USER").userId()));}
    @GetMapping("/review")public Response<?> pending(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->{store.actor(token,"OPERATOR","ADMIN");return service.pending();});}
    @PostMapping("/applications/{id}/review")public Response<?> review(@RequestHeader("Authorization")String token,@PathVariable String id,@RequestBody SupportService.Review r){return ApiResponses.execute(()->service.review(store.actor(token,"OPERATOR","ADMIN").userId(),id,r));}
    @PostMapping("/exchanges/{id}/cancel")public Response<?> cancel(@RequestHeader("Authorization")String token,@PathVariable String id){return ApiResponses.execute(()->service.cancel(store.actor(token,"USER").userId(),id));}
}
