package com.neurobyte.ratelimiter.config;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "ratelimiter.security")
public record RateLimiterSecurityProperties(
        String mode,
        List<String> trustedProxyCidrs
) {
    public RateLimiterSecurityProperties {
        mode = mode == null ? "LOCAL_DEMO" : mode.trim().toUpperCase();
        trustedProxyCidrs = trustedProxyCidrs == null ? List.of()
                : trustedProxyCidrs.stream().filter(value -> value != null && !value.isBlank()).toList();
        if (!mode.equals("LOCAL_DEMO") && !mode.equals("SECURED_INTEGRATION")) {
            throw new IllegalArgumentException("ratelimiter.security.mode must be LOCAL_DEMO or SECURED_INTEGRATION");
        }
    }

    public boolean localDemo() {
        return mode.equals("LOCAL_DEMO");
    }
}
