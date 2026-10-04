package com.dyx.market.trigger.rpc;

import com.dyx.market.market.reward.TaskProgressApplicationService;
import com.dyx.market.trigger.api.IMarketTaskProgressService;
import com.dyx.market.trigger.api.dto.TaskProgressEventDTO;
import com.dyx.market.trigger.api.dto.TaskProgressReceiptResponseDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import org.apache.dubbo.config.annotation.DubboService;

/** Compiled/scanned only in the market launcher; no public event submission endpoint. */
@DubboService(version = "1.0")
public class TaskProgressServiceRPC implements IMarketTaskProgressService {
    private final TaskProgressApplicationService application;
    public TaskProgressServiceRPC(TaskProgressApplicationService application) { this.application = application; }
    @Override public Response<TaskProgressReceiptResponseDTO> accept(TaskProgressEventDTO event) {
        return ApiResponses.execute(() -> application.accept(event));
    }
}
