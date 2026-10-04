package com.dyx.market.market.platform;
import com.dyx.market.trigger.api.IMarketPlatformMaintenance;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.apache.dubbo.config.annotation.DubboService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
@DubboService(version="1.0")
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
public class PlatformMaintenanceRPC implements IMarketPlatformMaintenance {
    private final GrowthService growth;private final ContributionService contributions;private final GameService games;private final ResourceFeedbackService feedback;private final SupportService support;
    public PlatformMaintenanceRPC(GrowthService growth,ContributionService contributions,GameService games,ResourceFeedbackService feedback,SupportService support){this.growth=growth;this.contributions=contributions;this.games=games;this.feedback=feedback;this.support=support;}
    public Response<Integer> recover(int db,int limit){return ApiResponses.execute(()->{
        if((db!=1&&db!=2)||limit<1||limit>20)throw AssetCommands.invalid("平台恢复范围非法");
        int result=games.recover(db,limit);if(db==1)result+=growth.recover(limit)+contributions.recover(limit)+feedback.recover(limit)+support.recover(limit);return result;
    });}
}
