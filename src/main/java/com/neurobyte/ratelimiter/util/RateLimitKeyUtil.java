package com.neurobyte.ratelimiter.util;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import com.neurobyte.ratelimiter.model.RateLimitRule;
import com.neurobyte.ratelimiter.model.RequestContext;
import com.neurobyte.ratelimiter.model.ScopeType;

/** Generates bounded v2 keys from an unambiguous, length-prefixed tuple. */
public final class RateLimitKeyUtil {
    private static final String KEY_NAMESPACE = "ratelimiter:v2";

    private RateLimitKeyUtil() { }

    public static String keyPrefix(RateLimitRule rule, RequestContext context) {
        return keyPrefix(rule, context, "default");
    }

    public static String keyPrefix(RateLimitRule rule, RequestContext context, String tenantNamespace) {
        String identity = switch (rule.getScopeType()) {
            case USER -> canonicalUser(context.getUserId());
            case IP -> canonicalIp(context.getIpAddress());
            case ENDPOINT -> context.getEndpoint();
            case GLOBAL -> "all";
        };
        String endpointPattern = rule.getEndpointPattern() == null ? "" : rule.getEndpointPattern();
        String digest = digest("redis-time-v1", tenantNamespace, rule.getRuleId(),
                rule.getRuntimeGeneration() == null ? "legacy" : rule.getRuntimeGeneration(),
                rule.getScopeType().name(), identity, endpointPattern);
        return KEY_NAMESPACE + ":" + digest;
    }

    private static String canonicalUser(String value) {
        if (value == null || value.isBlank()) return "unknown";
        return value;
    }

    private static String canonicalIp(String value) {
        if (value == null || value.isBlank()) return "unknown";
        try {
            return java.net.InetAddress.getByName(value).getHostAddress().toLowerCase(java.util.Locale.ROOT);
        } catch (java.net.UnknownHostException ex) {
            return value.toLowerCase(java.util.Locale.ROOT);
        }
    }

    private static String digest(String... values) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            for (String value : values) {
                byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
                sha256.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                sha256.update(bytes);
            }
            return HexFormat.of().formatHex(sha256.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }
}
