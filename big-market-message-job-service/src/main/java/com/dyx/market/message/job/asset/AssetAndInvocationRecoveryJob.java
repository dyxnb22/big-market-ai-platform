package com.dyx.market.message.job.asset;
import com.dyx.market.trigger.api.IAccountAssetService;
import com.dyx.market.trigger.api.IChatbotInvocationMaintenance;
import com.dyx.market.trigger.api.response.Response;
import com.xxl.job.core.handler.annotation.XxlJob;
import org.apache.dubbo.config.annotation.DubboReference;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AssetAndInvocationRecoveryJob {
    @DubboReference(version="1.0",check=false,retries=0,timeout=60000) private IAccountAssetService account;
    @DubboReference(version="1.0",check=false,retries=0,timeout=60000) private IChatbotInvocationMaintenance chatbot;
    @Value("${platform.assets.recovery-enabled:false}") private boolean enabled;
    @XxlJob("AssetAndInvocationRecoveryJob_DB1") public void db1(){recover(1);}
    @XxlJob("AssetAndInvocationRecoveryJob_DB2") public void db2(){recover(2);}
    private void recover(int db){if(!enabled)return;confirmed(chatbot.recover(db,20));confirmed(account.expireReady(db,20));}
    private void confirmed(Response<Integer> result){if(result==null||!"0000".equals(result.getCode())||result.getData()==null)throw new IllegalStateException("Recovery batch unconfirmed");}
}
