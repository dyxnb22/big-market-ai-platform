package com.dyx.market.starter.web.config;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ResponseHttpStatusAdviceTest {
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Controller())
            .setControllerAdvice(new ResponseHttpStatusAdvice()).build();

    @Test
    void explicitAdmissionStatusesAndRetryHintsSurviveBodyAdvice() throws Exception {
        mvc.perform(get("/limit")).andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.code").value("AI_RATE_LIMIT"));
        mvc.perform(get("/unavailable")).andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "5"));
    }

    @Test
    void ordinaryEnvelopesRetainCanonicalBusinessAndServerStatusMapping() throws Exception {
        mvc.perform(get("/game")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GAME_NOT_ACCEPTED"));
        mvc.perform(get("/error")).andExpect(status().isInternalServerError());
    }

    public record Reply(String code) {
        public String getCode() { return code; }
    }

    @RestController
    static class Controller {
        @GetMapping("/limit") ResponseEntity<Reply> limit() {
            return ResponseEntity.status(429).header("Retry-After", "60").body(new Reply("AI_RATE_LIMIT"));
        }
        @GetMapping("/unavailable") ResponseEntity<Reply> unavailable() {
            return ResponseEntity.status(503).header("Retry-After", "5").body(new Reply("AI_RATE_LIMIT"));
        }
        @GetMapping("/game") Reply game() { return new Reply("GAME_NOT_ACCEPTED"); }
        @GetMapping("/error") Reply error() { return new Reply("0001"); }
    }
}
