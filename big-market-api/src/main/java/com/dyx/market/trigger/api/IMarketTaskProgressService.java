package com.dyx.market.trigger.api;

import com.dyx.market.trigger.api.dto.TaskProgressEventDTO;
import com.dyx.market.trigger.api.dto.TaskProgressReceiptResponseDTO;
import com.dyx.market.trigger.api.response.Response;

/** message-job delivers facts; market verifies and persists progress without granting credit. */
public interface IMarketTaskProgressService {
    Response<TaskProgressReceiptResponseDTO> accept(TaskProgressEventDTO event);
}
