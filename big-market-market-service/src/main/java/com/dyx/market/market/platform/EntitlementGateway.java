package com.dyx.market.market.platform;
import com.dyx.market.trigger.api.IAccountEntitlementService;
import com.dyx.market.trigger.api.dto.*;
import org.apache.dubbo.config.annotation.DubboReference;
import org.springframework.stereotype.Component;
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
public class EntitlementGateway {
    @DubboReference(version="1.0",check=false,retries=0,timeout=5000)private IAccountEntitlementService account;
    public EntitlementReceiptDTO grant(EntitlementGrantDTO r){return MarketAssets.checked(account.grant(r));}
    public EntitlementReceiptDTO cancel(EntitlementGrantDTO r){return MarketAssets.checked(account.cancel(r));}
    public EntitlementReceiptDTO query(String user,String id){return MarketAssets.checked(account.query(user,id));}
    public java.util.List<EntitlementBatchDTO> batches(String user){return MarketAssets.checked(account.batches(user));}
}
