package com.dyx.market.account.provider;
import com.dyx.market.account.asset.EntitlementLedger;
import com.dyx.market.trigger.api.IAccountEntitlementService;
import com.dyx.market.trigger.api.dto.*;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.apache.dubbo.config.annotation.DubboService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
@DubboService(version="1.0")
@ConditionalOnProperty(name="account.assets.storage-enabled",havingValue="true")
public class AccountEntitlementServiceRPC implements IAccountEntitlementService {
    private final EntitlementLedger ledger;public AccountEntitlementServiceRPC(EntitlementLedger ledger){this.ledger=ledger;}
    public Response<EntitlementReceiptDTO> grant(EntitlementGrantDTO r){return ApiResponses.execute(()->ledger.grant(r));}
    public Response<EntitlementReceiptDTO> cancel(EntitlementGrantDTO r){return ApiResponses.execute(()->ledger.cancel(r));}
    public Response<EntitlementReceiptDTO> query(String user,String id){return ApiResponses.execute(()->ledger.query(user,id));}
    public Response<java.util.List<EntitlementBatchDTO>> batches(String user){return ApiResponses.execute(()->ledger.batches(user));}
}
