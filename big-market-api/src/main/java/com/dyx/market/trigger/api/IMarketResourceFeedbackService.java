package com.dyx.market.trigger.api;
import com.dyx.market.trigger.api.dto.ResourceFeedbackRequestDTO;
import com.dyx.market.trigger.api.response.Response;
public interface IMarketResourceFeedbackService {
    Response<Boolean> reserve(ResourceFeedbackRequestDTO original);
    Response<Boolean> cancel(ResourceFeedbackRequestDTO original);
    Response<Boolean> confirm(String userId,String invocationId);
}
