package com.dyx.market.market.reward;

import com.dyx.market.trigger.api.dto.RewardClaimResponseDTO;
import com.dyx.market.trigger.api.dto.SignInResponseDTO;
import com.dyx.market.trigger.api.dto.SignHistoryPageResponseDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import com.dyx.market.trigger.support.AuthenticatedUserSupport;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PathVariable;

@RestController
@CrossOrigin("${app.config.cross-origin}")
@RequestMapping("/api/${app.config.api-version}/rewards")
public class RewardController {
    private final RewardApplicationService application;
    private final AuthenticatedUserSupport users;
    private final CalendarSignRewardApplicationService signs;

    public RewardController(RewardApplicationService application, AuthenticatedUserSupport users,
                            CalendarSignRewardApplicationService signs) {
        this.application = application;
        this.users = users;
        this.signs = signs;
    }

    @GetMapping("/first-draw")
    public Response<RewardClaimResponseDTO> firstDraw() {
        return ApiResponses.execute(() -> application.firstDraw(users.requireUserId()));
    }

    @PostMapping("/first-draw/claim")
    public Response<RewardClaimResponseDTO> claim() {
        return ApiResponses.execute(() -> application.claimFirstDraw(users.requireUserId()));
    }

    @GetMapping("/sign-in")
    public Response<SignInResponseDTO> signStatus() {
        return ApiResponses.execute(() -> signs.status(users.requireUserId()));
    }

    @GetMapping("/sign-in/history")
    public Response<SignHistoryPageResponseDTO> signHistory(@RequestParam(required = false) String beforeDay) {
        return ApiResponses.execute(() -> signs.history(users.requireUserId(), beforeDay));
    }

    @PostMapping("/sign-in/{day}/continue")
    public Response<SignInResponseDTO> continueSign(@PathVariable String day) {
        return ApiResponses.execute(() -> signs.continueOriginal(users.requireUserId(), day));
    }
}
