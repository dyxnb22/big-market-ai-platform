package com.dyx.market.market.platform;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
@RestController
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
@RequestMapping("/api/${app.config.api-version:v1}/platform/reports")
public class PlatformMetricsController {
    private final PlatformStore store;private final PlatformMetrics metrics;
    public PlatformMetricsController(PlatformStore store,PlatformMetrics metrics){this.store=store;this.metrics=metrics;}
    @GetMapping("/public")public Response<?> report(){long now=System.currentTimeMillis();return ApiResponses.execute(()->metrics.report(now-30L*86400000,now,null,null,true));}
    @GetMapping("/operations")public Response<?> operations(@RequestHeader("Authorization")String token,@RequestParam long from,@RequestParam long until,@RequestParam(required=false)String channel,@RequestParam(required=false)String campaign){return ApiResponses.execute(()->{store.actor(token,"OPERATOR","ADMIN");return metrics.report(from,until,channel,campaign,false);});}
}
