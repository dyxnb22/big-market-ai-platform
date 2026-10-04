package com.dyx.market.market.platform;

import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(name = "platform.growth.storage-enabled", havingValue = "true")
@RequestMapping("/api/${app.config.api-version:v1}/platform/operations")
public class PlatformOperationsController {
    private final PlatformStore store;
    private final RewardPublicationService rewards;
    private final GrowthPublicationService growth;
    private final ResourceProductPublicationService products;
    private final PlatformOperationsService operations;

    public PlatformOperationsController(PlatformStore store, RewardPublicationService rewards,
            GrowthPublicationService growth, ResourceProductPublicationService products, PlatformOperationsService operations) {
        this.store = store; this.rewards = rewards; this.growth = growth; this.products = products; this.operations = operations;
    }

    private String actor(String token) { return store.actor(token, "OPERATOR", "ADMIN").userId(); }

    @GetMapping
    public Response<?> dashboard(@RequestHeader("Authorization") String token) {
        return ApiResponses.execute(() -> { actor(token); return operations.dashboard(); });
    }
    @PostMapping("/budgets")
    public Response<?> budget(@RequestHeader("Authorization") String token, @RequestBody PlatformCommands.Budget command) {
        return ApiResponses.execute(() -> rewards.budget(actor(token), command));
    }
    @PostMapping("/rules")
    public Response<?> rule(@RequestHeader("Authorization") String token, @RequestBody PlatformCommands.Rule command) {
        return ApiResponses.execute(() -> rewards.rule(actor(token), command));
    }
    @PostMapping("/channels")
    public Response<?> channel(@RequestHeader("Authorization") String token, @RequestBody PlatformCommands.Channel command) {
        return ApiResponses.execute(() -> growth.channel(actor(token), command));
    }
    @PostMapping("/campaigns")
    public Response<?> campaign(@RequestHeader("Authorization") String token, @RequestBody PlatformCommands.Campaign command) {
        return ApiResponses.execute(() -> growth.campaign(actor(token), command));
    }
    @PostMapping("/codes")
    public Response<?> code(@RequestHeader("Authorization") String token, @RequestBody PlatformCommands.Code command) {
        return ApiResponses.execute(() -> growth.code(actor(token), command));
    }
    @PostMapping("/themes")
    public Response<?> theme(@RequestHeader("Authorization") String token, @RequestBody PlatformCommands.Theme command) {
        return ApiResponses.execute(() -> growth.theme(actor(token), command));
    }
    @PostMapping("/products")
    public Response<?> product(@RequestHeader("Authorization") String token, @RequestBody PlatformCommands.Product command) {
        return ApiResponses.execute(() -> products.publish(actor(token), command));
    }
    @GetMapping("/audit")
    public Response<?> audit(@RequestHeader("Authorization") String token, @RequestParam(defaultValue = "9223372036854775807") long before) {
        return ApiResponses.execute(() -> { actor(token); return operations.audit(before); });
    }
    @GetMapping("/recovery")
    public Response<?> recovery(@RequestHeader("Authorization") String token) {
        return ApiResponses.execute(() -> { actor(token); return operations.recovery(); });
    }
    @PostMapping("/recovery/resume")
    public Response<?> resume(@RequestHeader("Authorization") String token, @RequestBody PlatformCommands.Resume command) {
        return ApiResponses.execute(() -> operations.resume(actor(token), command));
    }
}
