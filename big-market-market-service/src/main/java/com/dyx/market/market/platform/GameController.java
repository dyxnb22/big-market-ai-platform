package com.dyx.market.market.platform;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
@RestController
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
@RequestMapping("/api/${app.config.api-version:v1}/platform/game")
public class GameController {
    private final PlatformStore store;private final GameService games;private final MarketAssets assets;
    public GameController(PlatformStore store,GameService games,MarketAssets assets){this.store=store;this.games=games;this.assets=assets;}
    @GetMapping("/balance") public Response<?> balance(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->assets.balance(store.actor(token,"USER").userId()));}
    @PostMapping("/sign") public Response<?> sign(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->assets.sign(store.actor(token,"USER").userId()));}
    @PostMapping("/games") public Response<?> start(@RequestHeader("Authorization")String token,@RequestBody GameService.Start request){return ApiResponses.execute(()->games.start(store.actor(token,"USER").userId(),request));}
    @GetMapping("/games") public Response<?> recent(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->games.recent(store.actor(token,"USER").userId()));}
    @GetMapping("/games/{id}") public Response<?> query(@RequestHeader("Authorization")String token,@PathVariable String id){return ApiResponses.execute(()->games.query(store.actor(token,"USER").userId(),id));}
    @PostMapping("/games/{id}/moves") public Response<?> action(@RequestHeader("Authorization")String token,@PathVariable String id,@RequestBody GameService.Move request){return ApiResponses.execute(()->games.move(store.actor(token,"USER").userId(),id,request));}
    @PostMapping("/games/{id}/exit") public Response<?> exit(@RequestHeader("Authorization")String token,@PathVariable String id){return ApiResponses.execute(()->games.exit(store.actor(token,"USER").userId(),id));}
    @GetMapping("/first-use") public Response<?> task(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->games.firstTask(store.actor(token,"USER").userId(),false));}
    @PostMapping("/first-use/claim") public Response<?> claim(@RequestHeader("Authorization")String token){return ApiResponses.execute(()->games.firstTask(store.actor(token,"USER").userId(),true));}
}
