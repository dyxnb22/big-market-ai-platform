package com.dyx.market.chatbot.invocation;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
@RestController
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
@RequestMapping("/api/${app.config.api-version:v1}/ai/offers")
public class ModelOfferController {
    private final ModelOffers offers;private final AiIdentity identity;
    public ModelOfferController(ModelOffers offers,AiIdentity identity){this.offers=offers;this.identity=identity;}
    @GetMapping public Response<?> list(){return ApiResponses.execute(offers::list);}
    @PostMapping("/operations")public Response<?> publish(@RequestHeader("Authorization")String token,@RequestBody ModelOffers.Publish r){return ApiResponses.execute(()->{offers.publish(identity.operations(token),r);return java.util.Map.of("published",true);});}
    @PostMapping("/{id}/operations/pause")public Response<?> pause(@RequestHeader("Authorization")String token,@PathVariable String id){return ApiResponses.execute(()->{offers.pause(identity.operations(token),id);return java.util.Map.of("paused",true);});}
}
