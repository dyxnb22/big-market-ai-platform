package com.dyx.market.market.platform;
import com.dyx.market.trigger.api.IAccountAssetService;
import com.dyx.market.trigger.api.dto.*;
import com.dyx.market.trigger.api.response.Response;
import org.apache.dubbo.config.annotation.DubboReference;
import org.springframework.stereotype.Component;
import java.math.BigDecimal;
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
public class MarketAssets {
    @DubboReference(version="1.0",check=false,retries=0,timeout=5000) private IAccountAssetService rpc;
    public AssetBalanceDTO balance(String user){return checked(rpc.balance(user));}
    public GameSignReceiptDTO sign(String user){return checked(rpc.signGameCredit(user));}
    public AssetReceiptDTO reserve(AssetReserveRequestDTO request){return checked(rpc.reserve(request));}
    public AssetReceiptDTO activate(AssetReserveRequestDTO request){return checked(rpc.activate(request.getUserId(),request.getOperationId(),com.dyx.market.trigger.api.support.AssetCommands.fingerprint(request)));}
    public AssetReceiptDTO cancel(AssetReserveRequestDTO request){return checked(rpc.cancel(request));}
    public AssetReceiptDTO query(AssetReserveRequestDTO request){return checked(rpc.query(request.getUserId(),request.getOperationId()));}
    public AssetReceiptDTO finish(AssetReserveRequestDTO request,BigDecimal p,BigDecimal g){return checked(rpc.finish(AssetFinishRequestDTO.builder().userId(request.getUserId()).operationId(request.getOperationId()).inputHash(com.dyx.market.trigger.api.support.AssetCommands.fingerprint(request)).chargedCredit(p).chargedGameCredit(g).build()));}
    public static <T>T checked(Response<T> response){if(response==null||!"0000".equals(response.getCode())||response.getData()==null)throw new IllegalStateException("Account owner has not confirmed the operation");return response.getData();}
}
