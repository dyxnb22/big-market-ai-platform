package com.dyx.market.trigger.api;
import com.dyx.market.trigger.api.dto.*;
import com.dyx.market.trigger.api.response.Response;
import java.util.List;
public interface IAccountEntitlementService {
    Response<EntitlementReceiptDTO> grant(EntitlementGrantDTO original);
    Response<EntitlementReceiptDTO> cancel(EntitlementGrantDTO original);
    Response<EntitlementReceiptDTO> query(String userId,String operationId);
    Response<List<EntitlementBatchDTO>> batches(String userId);
}
