package com.neurobyte.ratelimiter.util;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import com.neurobyte.ratelimiter.model.RateLimitRule;
import com.neurobyte.ratelimiter.model.RequestContext;
import com.neurobyte.ratelimiter.model.ScopeType;

class RateLimitKeyUtilTest {
    @Test
    void identicalInputProducesIdenticalBoundedKey() {
        var rule = rule(ScopeType.USER, "rule-1", "/api/**");
        var context = RequestContext.builder().userId("alice").endpoint("/api/payments").build();
        assertThat(RateLimitKeyUtil.keyPrefix(rule, context)).isEqualTo(RateLimitKeyUtil.keyPrefix(rule, context));
        assertThat(RateLimitKeyUtil.keyPrefix(rule, context)).hasSizeLessThan(100).startsWith("ratelimiter:v2:");
    }

    @Test
    void delimiterAndSanitizationCollisionInputsRemainDistinct() {
        var rule = rule(ScopeType.USER, "rule:1", null);
        var first = RequestContext.builder().userId("a:b").endpoint("/x").build();
        var second = RequestContext.builder().userId("a_b").endpoint("/x").build();
        assertThat(RateLimitKeyUtil.keyPrefix(rule, first)).isNotEqualTo(RateLimitKeyUtil.keyPrefix(rule, second));
    }

    @Test
    void tenantNamespaceSeparatesOtherwiseIdenticalKeys() {
        var rule = rule(ScopeType.GLOBAL, "r1", null);
        var context = RequestContext.builder().endpoint("/x").build();
        assertThat(RateLimitKeyUtil.keyPrefix(rule, context, "tenant-a"))
                .isNotEqualTo(RateLimitKeyUtil.keyPrefix(rule, context, "tenant-b"));
    }

    @Test
    void supportsIpv4Ipv6AndSpecialEndpointPaths() {
        var ipRule = rule(ScopeType.IP, "ip-rule", "/api/**");
        var v4 = RequestContext.builder().ipAddress("192.0.2.1").endpoint("/api/a").build();
        var v6 = RequestContext.builder().ipAddress("2001:db8::1").endpoint("/api/a").build();
        assertThat(RateLimitKeyUtil.keyPrefix(ipRule, v4)).isNotEqualTo(RateLimitKeyUtil.keyPrefix(ipRule, v6));

        var endpointRule = rule(ScopeType.ENDPOINT, "ep-rule", null);
        var special = RequestContext.builder().endpoint("/api/a:b?x=1&y=%2F").build();
        var other = RequestContext.builder().endpoint("/api/a_b?x=1&y=%2F").build();
        assertThat(RateLimitKeyUtil.keyPrefix(endpointRule, special)).isNotEqualTo(RateLimitKeyUtil.keyPrefix(endpointRule, other));
    }

    private RateLimitRule rule(ScopeType scope, String id, String endpointPattern) {
        return RateLimitRule.builder().ruleId(id).scopeType(scope).endpointPattern(endpointPattern).build();
    }
}
