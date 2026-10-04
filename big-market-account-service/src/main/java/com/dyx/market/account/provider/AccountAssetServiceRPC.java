package com.dyx.market.account.provider;

import com.dyx.market.account.asset.AccountAssetApplicationService;
import com.dyx.market.trigger.api.IAccountAssetService;
import com.dyx.market.trigger.api.dto.*;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.apache.dubbo.config.annotation.DubboService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@DubboService(version = "1.0")
@ConditionalOnProperty(name = "account.assets.storage-enabled", havingValue = "true")
public class AccountAssetServiceRPC implements IAccountAssetService {
    private final AccountAssetApplicationService application;
    public AccountAssetServiceRPC(AccountAssetApplicationService application) { this.application=application; }
    public Response<AssetReceiptDTO> reserve(AssetReserveRequestDTO request) { return ApiResponses.execute(() -> application.reserve(request)); }
    public Response<AssetReceiptDTO> activate(String user, String operation, String hash) { return ApiResponses.execute(() -> application.activate(user,operation,hash)); }
    public Response<AssetReceiptDTO> finish(AssetFinishRequestDTO request) { return ApiResponses.execute(() -> application.finish(request)); }
    public Response<AssetReceiptDTO> cancel(AssetReserveRequestDTO request) { return ApiResponses.execute(() -> application.cancel(request)); }
    public Response<AssetReceiptDTO> query(String user,String operation) { return ApiResponses.execute(() -> application.query(user,operation)); }
    public Response<AssetBalanceDTO> balance(String user) { return ApiResponses.execute(() -> application.balance(user)); }
    public Response<Integer> expireReady(int database,int limit) { return ApiResponses.execute(() -> application.expireReady(database,limit)); }
    public Response<GameSignReceiptDTO> signGameCredit(String user) {return ApiResponses.execute(()->application.signGameCredit(user));}
    public Response<java.util.List<KeyWindowUsageDTO>> keyUsage(String user,String key){return ApiResponses.execute(()->application.keyUsage(user,key));}
}
