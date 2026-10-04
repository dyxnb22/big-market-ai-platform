package com.dyx.market.market.pool;

import com.dyx.market.trigger.api.dto.ActivityPoolDraftRequestDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import com.dyx.market.trigger.support.AuthenticatedUserSupport;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import jakarta.servlet.http.HttpServletRequest;
import com.dyx.market.types.common.OperationalAuthConstants;
import com.dyx.market.types.exception.AppException;
import com.dyx.market.types.enums.ResponseCode;

@RestController
@CrossOrigin("${app.config.cross-origin}")
@RequestMapping("/api/${app.config.api-version}")
public class ActivityPoolController {
    private final ActivityPoolApplicationService application;
    private final AuthenticatedUserSupport users;
    public ActivityPoolController(ActivityPoolApplicationService application, AuthenticatedUserSupport users) {
        this.application = application; this.users = users;
    }
    @GetMapping("/rewards/activities")
    public Response<List<ActivityPoolApplicationService.View>> list() { return ApiResponses.execute(() -> application.list(false)); }
    @GetMapping("/rewards/activities/history")
    public Response<List<ActivityPoolApplicationService.History>> history() { return ApiResponses.execute(() -> application.history(users.requireUserId())); }
    @PostMapping("/rewards/activities/orders/{orderId}/continue")
    public Response<ActivityPoolApplicationService.History> resume(@PathVariable String orderId) {
        return ApiResponses.execute(() -> application.continueOriginal(users.requireUserId(), orderId));
    }
    @GetMapping("/raffle/erp/activity-pools")
    public Response<List<ActivityPoolApplicationService.View>> operations() { return ApiResponses.execute(() -> application.list(true)); }
    @PostMapping("/raffle/erp/activity-pools")
    public Response<ActivityPoolApplicationService.View> create(@RequestBody ActivityPoolDraftRequestDTO draft, HttpServletRequest request) {
        return ApiResponses.execute(() -> application.create(draft, operator(request)));
    }
    @PostMapping("/raffle/erp/activity-pools/{activityId}/publish")
    public Response<ActivityPoolApplicationService.View> publish(@PathVariable long activityId, HttpServletRequest request) { return ApiResponses.execute(() -> application.publish(activityId, operator(request))); }
    @PostMapping("/raffle/erp/activity-pools/{activityId}/pause")
    public Response<ActivityPoolApplicationService.View> pause(@PathVariable long activityId, HttpServletRequest request) { return ApiResponses.execute(() -> application.pause(activityId, true, operator(request))); }
    @PostMapping("/raffle/erp/activity-pools/{activityId}/resume")
    public Response<ActivityPoolApplicationService.View> unpause(@PathVariable long activityId, HttpServletRequest request) { return ApiResponses.execute(() -> application.pause(activityId, false, operator(request))); }
    @PostMapping("/raffle/erp/activity-pools/{activityId}/close")
    public Response<ActivityPoolApplicationService.View> close(@PathVariable long activityId, HttpServletRequest request) { return ApiResponses.execute(() -> application.close(activityId, operator(request))); }
    private static String operator(HttpServletRequest request) {
        Object identity = request.getAttribute(OperationalAuthConstants.OPERATOR_ATTR);
        if (!(identity instanceof String value) || value.isBlank())
            throw new AppException(ResponseCode.APP_TOKEN_ERROR.getCode(), "运营身份尚未确认");
        return value;
    }
}
