package com.dyx.market.market.platform;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
@RequestMapping("/api/${app.config.api-version:v1}/platform/growth")
public class GrowthController {
    private final PlatformStore store;private final GrowthService growth;
    public GrowthController(PlatformStore store,GrowthService growth){this.store=store;this.growth=growth;}
    @GetMapping("/attribution") public Response<?> source(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->growth.attribution(store.actor(token,"USER").userId()));}
    @PostMapping("/attribution") public Response<?> bind(@RequestHeader("Authorization")String token,@RequestBody GrowthService.Source source){return ApiResponses.execute(()->growth.bind(store.actor(token,"USER").userId(),source));}
    @PostMapping("/codes/redeem") public Response<?> redeem(@RequestHeader("Authorization")String token,@RequestBody Map<String,String> input){return ApiResponses.execute(()->growth.redeem(store.actor(token,"USER").userId(),input.get("code")));}
    @GetMapping("/codes") public Response<?> codes(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->growth.codes(store.actor(token,"USER").userId()));}
    @PostMapping("/invitations") public Response<?> invite(@RequestHeader("Authorization")String token,@RequestBody Map<String,String> input){return ApiResponses.execute(()->growth.bindInvitation(store.actor(token,"USER").userId(),input.get("inviter")));}
    @GetMapping("/invitations") public Response<?> invitations(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->growth.invitations(store.actor(token,"USER").userId()));}
}
