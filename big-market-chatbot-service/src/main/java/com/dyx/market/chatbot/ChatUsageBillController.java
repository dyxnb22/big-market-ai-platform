package com.dyx.market.chatbot;

import com.dyx.market.chatbot.billing.ChatUsageBillService;
import com.dyx.market.trigger.api.dto.ChatUsageBillPageResponseDTO;
import com.dyx.market.trigger.api.dto.ChatUsageBillResponseDTO;
import com.dyx.market.trigger.api.dto.ChatbotAskResponseDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.types.enums.ResponseCode;
import org.springframework.web.bind.annotation.*;

@RestController
@CrossOrigin("${app.config.cross-origin}")
@RequestMapping("/api/${app.config.api-version}/chatbot/usage-bills")
public class ChatUsageBillController {
    private final ChatUsageBillService billService;

    public ChatUsageBillController(ChatUsageBillService billService) {
        this.billService = billService;
    }

    @GetMapping
    public Response<ChatUsageBillPageResponseDTO> list(@RequestHeader("Authorization") String token,
            @RequestParam(defaultValue = "20") int limit, @RequestParam(required = false) Long beforeId) {
        return ok(billService.list(token, limit, beforeId));
    }

    @GetMapping("/by-request")
    public Response<ChatUsageBillResponseDTO> byRequest(@RequestHeader("Authorization") String token,
            @RequestParam String requestId) {
        return ok(billService.byRequest(token, requestId));
    }

    @GetMapping("/{invocationId}")
    public Response<ChatUsageBillResponseDTO> detail(@RequestHeader("Authorization") String token,
            @PathVariable String invocationId) {
        return ok(billService.detail(token, invocationId));
    }

    @GetMapping("/{invocationId}/result")
    public Response<ChatbotAskResponseDTO> result(@RequestHeader("Authorization") String token,
            @PathVariable String invocationId) {
        return ok(billService.result(token, invocationId));
    }

    private static <T> Response<T> ok(T data) {
        return Response.<T>builder().code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo()).data(data).build();
    }
}
