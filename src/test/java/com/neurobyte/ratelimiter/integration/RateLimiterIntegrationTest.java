package com.neurobyte.ratelimiter.integration;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.neurobyte.ratelimiter.config.RedisIntegrationTestBase;

@SpringBootTest
@AutoConfigureMockMvc
class RateLimiterIntegrationTest extends RedisIntegrationTestBase {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @BeforeEach
    void setup() {
        redisTemplate.getConnectionFactory().getConnection().serverCommands().flushAll();
    }

    @Test
    void shouldCreateRuleAndEnforceLimit() throws Exception {
        String createRule = """
                {
                  "algorithmType": "FIXED_WINDOW",
                  "limit": 2,
                  "windowSizeSeconds": 60,
                  "scopeType": "USER",
                  "identifierValue": "user123",
                  "endpointPattern": "/api/payments",
                  "enabled": true
                }
                """;

        mockMvc.perform(post("/api/rules")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createRule))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ruleId").exists());

        String checkBody = """
                {
                  "endpoint": "/api/payments"
                }
                """;

        mockMvc.perform(post("/api/rate-limit/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(checkBody).with(user("user123")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(true));

        mockMvc.perform(post("/api/rate-limit/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(checkBody).with(user("user123")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(true));

        mockMvc.perform(post("/api/rate-limit/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(checkBody).with(user("user123")))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.allowed").value(false));
    }

    @Test
    void rejectsCallerSuppliedIdentityAndTimestampFields() throws Exception {
        mockMvc.perform(post("/api/rate-limit/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"endpoint":"/api/payments","userId":"victim","timestamp":"2000-01-01T00:00:00Z"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Request body is malformed or contains unsupported fields"));
    }

    @Test
    void userScopedRuleWithoutAuthenticatedPrincipalReturnsExplicitUnauthorized() throws Exception {
        mockMvc.perform(post("/api/rules")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"algorithmType":"FIXED_WINDOW","limit":2,"windowSizeSeconds":60,
                                "scopeType":"USER","identifierValue":"user123","endpointPattern":"/api/payments"}
                                """))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/rate-limit/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"endpoint":"/api/payments"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value(
                        "Authentication is required to evaluate a matching USER-scoped rule"));
    }

    @Test
    void rejectsInvalidEndpointWithStableValidationResponse() throws Exception {
        mockMvc.perform(post("/api/rate-limit/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"endpoint":"not-a-path"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Validation failed"))
                .andExpect(jsonPath("$.details[0]").value(org.hamcrest.Matchers.containsString("endpoint")));
    }
}
