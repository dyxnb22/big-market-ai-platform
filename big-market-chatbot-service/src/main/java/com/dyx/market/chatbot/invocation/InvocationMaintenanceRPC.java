package com.dyx.market.chatbot.invocation;
import com.dyx.market.trigger.api.IChatbotInvocationMaintenance;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.apache.dubbo.config.annotation.DubboService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
@DubboService(version="1.0")
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
public class InvocationMaintenanceRPC implements IChatbotInvocationMaintenance {
    private final SharedInvocationService service;private final ToolTaskService tools;public InvocationMaintenanceRPC(SharedInvocationService service,ToolTaskService tools){this.service=service;this.tools=tools;}
    public Response<Integer> recover(int db,int limit){return ApiResponses.execute(()->service.recover(db,limit));}
    public Response<Integer> recoverTools(int db,int limit){return ApiResponses.execute(()->tools.recover(db,limit));}
}
