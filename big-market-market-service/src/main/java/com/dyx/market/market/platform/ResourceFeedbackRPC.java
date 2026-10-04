package com.dyx.market.market.platform;
import com.dyx.market.trigger.api.IMarketResourceFeedbackService;
import com.dyx.market.trigger.api.dto.ResourceFeedbackRequestDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.apache.dubbo.config.annotation.DubboService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
@DubboService(version="1.0")
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
public class ResourceFeedbackRPC implements IMarketResourceFeedbackService {
    private final ResourceFeedbackService service;
    public ResourceFeedbackRPC(ResourceFeedbackService service){this.service=service;}
    public Response<Boolean> reserve(ResourceFeedbackRequestDTO original){return ApiResponses.execute(()->service.reserve(original));}
    public Response<Boolean> cancel(ResourceFeedbackRequestDTO original){return ApiResponses.execute(()->service.cancel(original));}
    public Response<Boolean> confirm(String user,String invocation){return ApiResponses.execute(()->service.confirm(user,invocation));}
}
