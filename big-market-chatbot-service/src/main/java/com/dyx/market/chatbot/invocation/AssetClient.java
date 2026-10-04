package com.dyx.market.chatbot.invocation;

import com.dyx.market.trigger.api.IAccountAssetService;
import com.dyx.market.trigger.api.dto.*;
import com.dyx.market.trigger.api.response.Response;
import org.apache.dubbo.config.annotation.DubboReference;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import java.math.BigDecimal;

@Component
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
public class AssetClient {
    @DubboReference(version="1.0",check=false,retries=0,timeout=5000) private IAccountAssetService account;
    public AssetReceiptDTO reserve(AssetReserveRequestDTO r){return receipt(account.reserve(r));}
    public AssetReceiptDTO activate(AssetReserveRequestDTO r,String hash){return receipt(account.activate(r.getUserId(),r.getOperationId(),hash));}
    public AssetReceiptDTO query(AssetReserveRequestDTO r){return receipt(account.query(r.getUserId(),r.getOperationId()));}
    public AssetReceiptDTO cancel(AssetReserveRequestDTO r){return receipt(account.cancel(r));}
    public AssetReceiptDTO finish(AssetReserveRequestDTO r,String hash,BigDecimal charged){return receipt(account.finish(AssetFinishRequestDTO.builder()
            .userId(r.getUserId()).operationId(r.getOperationId()).inputHash(hash).chargedCredit(charged).chargedGameCredit(BigDecimal.ZERO).build()));}
    public AssetBalanceDTO balance(String user){return receipt(account.balance(user));}
    public java.util.List<KeyWindowUsageDTO> keyUsage(String user,String key){return receipt(account.keyUsage(user,key));}
    private static <T>T receipt(Response<T> r){if(r==null || !"0000".equals(r.getCode()) || r.getData()==null)throw new IllegalStateException("Account operation needs confirmation");return r.getData();}
}
