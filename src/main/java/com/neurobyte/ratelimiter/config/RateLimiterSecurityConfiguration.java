package com.neurobyte.ratelimiter.config;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.neurobyte.ratelimiter.dto.response.ApiErrorResponse;

@Configuration
@EnableMethodSecurity
@EnableConfigurationProperties(RateLimiterSecurityProperties.class)
public class RateLimiterSecurityConfiguration {

    @Bean
    @ConditionalOnMissingBean(SecurityFilterChain.class)
    SecurityFilterChain rateLimiterSecurityFilterChain(HttpSecurity http, RateLimiterSecurityProperties properties,
            ObjectMapper objectMapper)
            throws Exception {
        http.csrf(csrf -> csrf.disable());
        http.exceptionHandling(errors -> errors
                .authenticationEntryPoint((request, response, exception) -> writeSecurityError(
                        objectMapper, response, 401, "Unauthorized", "Authentication is required"))
                .accessDeniedHandler((request, response, exception) -> writeSecurityError(
                        objectMapper, response, 403, "Forbidden", "Administrator role is required")));
        if (properties.localDemo()) {
            http.authorizeHttpRequests(requests -> requests.anyRequest().permitAll());
        } else {
            http.authorizeHttpRequests(requests -> requests
                    .requestMatchers("/api/rules", "/api/rules/**").hasRole("ADMIN")
                    .anyRequest().authenticated());
        }
        return http.build();
    }

    private void writeSecurityError(ObjectMapper mapper, jakarta.servlet.http.HttpServletResponse response,
            int status, String error, String message) throws java.io.IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), ApiErrorResponse.builder()
                .timestamp(Instant.now()).status(status).error(error).message(message).details(List.of()).build());
    }

    @Bean
    Clock rateLimiterClock() {
        return Clock.systemUTC();
    }

    @Bean
    Jackson2ObjectMapperBuilderCustomizer strictJsonRequests() {
        return builder -> builder.featuresToEnable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }
}
