package com.dyx.market.trigger.api;

import com.dyx.market.trigger.api.dto.*;
import com.dyx.market.trigger.api.response.Response;

/** Same-user asset/Key reservation. NOT_FOUND is not permission to forget a late command. */
public interface IAccountAssetService {
    Response<AssetReceiptDTO> reserve(AssetReserveRequestDTO request);
    Response<AssetReceiptDTO> activate(String userId, String operationId, String inputHash);
    Response<AssetReceiptDTO> finish(AssetFinishRequestDTO request);
    Response<AssetReceiptDTO> cancel(AssetReserveRequestDTO originalRequest);
    Response<AssetReceiptDTO> query(String userId, String operationId);
    Response<AssetBalanceDTO> balance(String userId);
    Response<Integer> expireReady(int database, int limit);
    Response<GameSignReceiptDTO> signGameCredit(String userId);
    Response<java.util.List<KeyWindowUsageDTO>> keyUsage(String userId,String keyId);
}
