package com.neurobyte.ratelimiter.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.neurobyte.ratelimiter.config.RateLimiterSecurityConfiguration;
import com.neurobyte.ratelimiter.exception.MissingUserIdentityException;
import com.neurobyte.ratelimiter.model.RateLimitCheckResult;
import com.neurobyte.ratelimiter.model.RateLimitDecision;
import com.neurobyte.ratelimiter.model.RequestContext;
import com.neurobyte.ratelimiter.service.RateLimitService;
import com.neurobyte.ratelimiter.util.ClientIpResolver;

@WebMvcTest(controllers = RateLimitController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(RateLimiterSecurityConfiguration.class)
@TestPropertySource(properties = "ratelimiter.security.mode=LOCAL_DEMO")
class RateLimitControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private RateLimitService rateLimitService;

    @MockBean
    private ClientIpResolver clientIpResolver;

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

        var context = ArgumentCaptor.forClass(RequestContext.class);
        verify(rateLimitService).check(context.capture());
        assertThat(context.getValue().getUserId()).isNull();
        assertThat(context.getValue().getTimestamp()).isNotNull();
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

    @Test
    void shouldReturnExplicit401WhenAnonymousRequestMatchesUserPolicy() throws Exception {
        when(rateLimitService.check(any())).thenThrow(new MissingUserIdentityException());
        mockMvc.perform(post("/api/rate-limit/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"endpoint\":\"/api/payments\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value(
                        "Authentication is required to evaluate a matching USER-scoped rule"));
        var context = ArgumentCaptor.forClass(RequestContext.class);
        verify(rateLimitService).check(context.capture());
        assertThat(context.getValue().getUserId()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"userId\":\"victim\"",
            "\"ipAddress\":\"192.0.2.1\"",
            "\"timestamp\":\"2000-01-01T00:00:00Z\""
    })
    void shouldRejectCallerSuppliedTrustFields(String field) throws Exception {
        mockMvc.perform(post("/api/rate-limit/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"endpoint\":\"/api/payments\"," + field + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "Request body is malformed or contains unsupported fields"));
        verifyNoInteractions(rateLimitService);
    }

    @Nested
    @TestPropertySource(properties = "ratelimiter.security.mode=SECURED_INTEGRATION")
    class SecuredIntegration {
        @Autowired
        private MockMvc securedMvc;

        @Autowired
        private RateLimitService securedService;

        @Test
        void shouldRejectUnauthenticatedCheckBeforeCallingService() throws Exception {
            securedMvc.perform(post("/api/rate-limit/check")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"endpoint\":\"/api/payments\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.message").value("Authentication is required"));
            verifyNoInteractions(securedService);
        }

        @Test
        void shouldUseAuthenticatedPrincipalForUserIdentity() throws Exception {
            when(securedService.check(any())).thenReturn(RateLimitCheckResult.builder()
                    .allowed(true).algorithmUsed("NONE").remaining(Long.MAX_VALUE)
                    .retryAfterSeconds(0).message("Request allowed").decisions(List.of()).build());
            securedMvc.perform(post("/api/rate-limit/check").with(user("alice"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"endpoint\":\"/api/payments\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.allowed").value(true));
            var context = ArgumentCaptor.forClass(RequestContext.class);
            verify(securedService).check(context.capture());
            assertThat(context.getValue().getUserId()).isEqualTo("alice");
        }
    }
}
