package com.neurobyte.ratelimiter.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.neurobyte.ratelimiter.config.RateLimiterSecurityConfiguration;
import com.neurobyte.ratelimiter.model.AlgorithmType;
import com.neurobyte.ratelimiter.model.RateLimitRule;
import com.neurobyte.ratelimiter.model.ScopeType;
import com.neurobyte.ratelimiter.service.RuleService;

@WebMvcTest(controllers = RuleController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(RateLimiterSecurityConfiguration.class)
@TestPropertySource(properties = "ratelimiter.security.mode=LOCAL_DEMO")
class RuleControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private RuleService ruleService;

    @Test
    void shouldCreateRule() throws Exception {
        RateLimitRule stored = RateLimitRule.builder()
                .ruleId("rule-1")
                .algorithmType(AlgorithmType.FIXED_WINDOW)
                .limit(10)
                .windowSizeSeconds(60)
                .scopeType(ScopeType.USER)
                .identifierValue("user123")
                .enabled(true)
                .build();

        when(ruleService.createRule(any())).thenReturn(stored);

        String body = """
                {
                  "algorithmType": "FIXED_WINDOW",
                  "limit": 10,
                  "windowSizeSeconds": 60,
                  "scopeType": "USER",
                  "identifierValue": "user123",
                  "enabled": true
                }
                """;

        mockMvc.perform(post("/api/rules")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ruleId").value("rule-1"));
    }

    @Test
    void shouldValidateRequest() throws Exception {
        String body = """
                {
                  "algorithmType": "FIXED_WINDOW",
                  "limit": 0,
                  "windowSizeSeconds": 60,
                  "scopeType": "USER"
                }
                """;

        mockMvc.perform(post("/api/rules")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Validation failed"))
                .andExpect(jsonPath("$.details").isArray());
        verifyNoInteractions(ruleService);
    }

    @Test
    void shouldGetRule() throws Exception {
        RateLimitRule stored = RateLimitRule.builder()
                .ruleId("rule-1")
                .algorithmType(AlgorithmType.FIXED_WINDOW)
                .limit(10)
                .windowSizeSeconds(60)
                .scopeType(ScopeType.GLOBAL)
                .enabled(true)
                .build();

        when(ruleService.getRule("rule-1")).thenReturn(stored);

        mockMvc.perform(get("/api/rules/rule-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.algorithmType").value("FIXED_WINDOW"));
    }

    @Nested
    @TestPropertySource(properties = "ratelimiter.security.mode=SECURED_INTEGRATION")
    class SecuredIntegration {
        @Autowired
        private MockMvc securedMvc;

        @Autowired
        private RuleService securedService;

        @ParameterizedTest
        @CsvSource({
                "GET, /api/rules", "GET, /api/rules/rule-1", "POST, /api/rules",
                "PUT, /api/rules/rule-1", "DELETE, /api/rules/rule-1"
        })
        void shouldRejectAnonymousManagementRequests(String method, String path) throws Exception {
            securedMvc.perform(request(HttpMethod.valueOf(method), path)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.message").value("Authentication is required"));
            verifyNoInteractions(securedService);
        }

        @ParameterizedTest
        @CsvSource({
                "GET, /api/rules", "GET, /api/rules/rule-1", "POST, /api/rules",
                "PUT, /api/rules/rule-1", "DELETE, /api/rules/rule-1"
        })
        void shouldRejectNonAdminManagementRequests(String method, String path) throws Exception {
            securedMvc.perform(request(HttpMethod.valueOf(method), path).with(user("reader").roles("USER"))
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.message").value("Administrator role is required"));
            verifyNoInteractions(securedService);
        }

        @Test
        void shouldAllowAdminToCreateAndReadRules() throws Exception {
            var stored = RateLimitRule.builder().ruleId("rule-1").algorithmType(AlgorithmType.FIXED_WINDOW)
                    .scopeType(ScopeType.GLOBAL).limit(10).windowSizeSeconds(60).enabled(true).build();
            when(securedService.createRule(any())).thenReturn(stored);
            when(securedService.getRule("rule-1")).thenReturn(stored);
            securedMvc.perform(post("/api/rules").with(user("administrator").roles("ADMIN"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"algorithmType":"FIXED_WINDOW","limit":10,
                                     "windowSizeSeconds":60,"scopeType":"GLOBAL","enabled":true}
                                    """))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.ruleId").value("rule-1"));
            securedMvc.perform(get("/api/rules/rule-1").with(user("administrator").roles("ADMIN")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ruleId").value("rule-1"));
        }

        @Test
        void shouldStillValidateAuthenticatedAdminRequests() throws Exception {
            securedMvc.perform(post("/api/rules").with(user("administrator").roles("ADMIN"))
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Validation failed"));
            verifyNoInteractions(securedService);
        }
    }
}
