package com.dyx.market.message.job.asset;
import com.dyx.market.trigger.api.IMarketPlatformMaintenance;
import com.dyx.market.trigger.api.IChatbotInvocationMaintenance;
import com.dyx.market.trigger.api.response.Response;
import com.xxl.job.core.handler.annotation.XxlJob;
import org.apache.dubbo.config.annotation.DubboReference;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
@Component
public class PlatformWorkflowRecoveryJob {
    @DubboReference(version="1.0",check=false,retries=0,timeout=60000)private IMarketPlatformMaintenance market;
    @DubboReference(version="1.0",check=false,retries=0,timeout=60000)private IChatbotInvocationMaintenance chatbot;
    @Value("${platform.workflows.recovery-enabled:false}")private boolean enabled;
    @XxlJob("PlatformWorkflowRecoveryJob_DB1")public void db1(){run(1);}
    @XxlJob("PlatformWorkflowRecoveryJob_DB2")public void db2(){run(2);}
    private void run(int db){if(!enabled)return;confirmed(market.recover(db,20));confirmed(chatbot.recoverTools(db,10));}
    private void confirmed(Response<Integer> r){if(r==null||!"0000".equals(r.getCode())||r.getData()==null)throw new IllegalStateException("Platform workflow batch unconfirmed");}
}
