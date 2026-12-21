package com.neurobyte.ratelimiter.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.neurobyte.ratelimiter.model.RateLimitCheckResult;
import com.neurobyte.ratelimiter.model.RateLimitDecision;
import com.neurobyte.ratelimiter.service.RateLimitService;
import com.neurobyte.ratelimiter.util.ClientIpResolver;
import java.time.Clock;
import java.time.Instant;

@WebMvcTest(controllers = RateLimitController.class)
class RateLimitControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private RateLimitService rateLimitService;

    @MockBean
    private ClientIpResolver clientIpResolver;

    @MockBean
    private Clock clock;

    @BeforeEach
    void setServerTime() {
        when(clock.instant()).thenReturn(Instant.now());
    }

    @Test
    void shouldReturnOkWhenAllowed() throws Exception {
        when(rateLimitService.check(any())).thenReturn(
                RateLimitCheckResult.builder()
                        .allowed(true)
                        .algorithmUsed("FIXED_WINDOW")
                        .remaining(4)
                        .retryAfterSeconds(0)
                        .message("Request allowed")
                        .decisions(List.of(
                                RateLimitDecision.builder()
                                        .ruleId("rule-1")
                                        .algorithm("FIXED_WINDOW")
                                        .allowed(true)
                                        .remaining(4)
                                        .retryAfterSeconds(0)
                                        .message("ok")
                                        .build()
                        ))
                        .build()
        );

        String body = """
                {
                  "endpoint": "/api/payments"
                }
                """;

        mockMvc.perform(post("/api/rate-limit/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(true));
    }

    @Test
    void shouldReturn429WhenBlocked() throws Exception {
        when(rateLimitService.check(any())).thenReturn(
                RateLimitCheckResult.builder()
                        .allowed(false)
                        .algorithmUsed("TOKEN_BUCKET")
                        .remaining(0)
                        .retryAfterSeconds(2)
                        .message("Rate limit exceeded")
                        .decisions(List.of())
                        .build()
        );

        String body = """
                {
                  "endpoint": "/api/payments"
                }
                """;

        mockMvc.perform(post("/api/rate-limit/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.retryAfterSeconds").value(2));
    }
}
