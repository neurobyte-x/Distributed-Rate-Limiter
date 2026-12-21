package com.neurobyte.ratelimiter.util;

import java.util.Arrays;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import com.neurobyte.ratelimiter.config.RateLimiterSecurityProperties;

@Component
public class ClientIpResolver {
    private final List<CidrRange> trustedProxies;

    public ClientIpResolver(RateLimiterSecurityProperties properties) {
        this.trustedProxies = properties.trustedProxyCidrs().stream().map(CidrRange::parse).toList();
    }

    public String resolve(HttpServletRequest request) {
        String peer = request.getRemoteAddr();
        if (trustedProxies.isEmpty() || trustedProxies.stream().noneMatch(range -> range.contains(peer))) return peer;

        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded == null || forwarded.isBlank()) return peer;
        List<String> chain = Arrays.stream(forwarded.split(",", -1)).map(String::trim).toList();
        if (chain.stream().anyMatch(value -> value.isBlank() || !value.matches("[0-9a-fA-F:.]+"))) return peer;

        String current = peer;
        for (int i = chain.size() - 1; i >= 0; i--) {
            String trustedHop = current;
            if (trustedProxies.stream().noneMatch(range -> range.contains(trustedHop))) break;
            current = chain.get(i);
        }
        return current;
    }
}
