package com.neurobyte.ratelimiter.integration;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import com.neurobyte.ratelimiter.config.RedisIntegrationTestBase;

@SpringBootTest(properties = "ratelimiter.security.mode=SECURED_INTEGRATION")
@AutoConfigureMockMvc
class SecuredModeAuthorizationTest extends RedisIntegrationTestBase {
    @Autowired
    private MockMvc mockMvc;

    @Test
    void ruleManagementRequiresAuthenticatedAdmin() throws Exception {
        mockMvc.perform(get("/api/rules"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Authentication is required"));

        mockMvc.perform(get("/api/rules").with(user("reader")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Administrator role is required"));

        mockMvc.perform(get("/api/rules").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());
    }
}
