package com.neurobyte.ratelimiter.strategy;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import com.neurobyte.ratelimiter.config.RedisScriptTestSupport;
import com.neurobyte.ratelimiter.model.AlgorithmType;

class FixedWindowStrategyTest extends RedisScriptTestSupport {
    @Test
    void expiresExactlyAtBoundaryAndBlockedRequestsDoNotExtendIt() {
        var rule = rule(AlgorithmType.FIXED_WINDOW);
        var strategy = strategy(rule.getAlgorithmType(), clock);
        String key = key(rule);
        at(0);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        at(9_998);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        assertThat(expiry(key)).isEqualTo(BASE + 10_000);
        at(9_999);
        var blocked = strategy.evaluate(rule, context);
        assertThat(blocked.isAllowed()).isFalse();
        assertThat(blocked.getRetryAfterSeconds()).isEqualTo(1);
        assertThat(hashLong(key, "count")).isEqualTo(3); // Denied attempts still count.
        assertThat(expiry(key)).isEqualTo(BASE + 10_000);
        at(10_000);
        assertThat(redis.hasKey(key)).isFalse();
        var atBoundary = strategy.evaluate(rule, context);
        assertThat(atBoundary.isAllowed()).isTrue();
        assertThat(atBoundary.getRemaining()).isEqualTo(1);
        assertThat(hashLong(key, "start")).isEqualTo(BASE + 10_000);
        assertThat(expiry(key)).isEqualTo(BASE + 20_000);
        at(10_001);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        assertThat(strategy.evaluate(rule, context).isAllowed()).isFalse();
    }

    @Test
    void truncatesMicrosecondsWithoutMovingBoundaryEarly() {
        var rule = rule(AlgorithmType.FIXED_WINDOW);
        rule.setLimit(1);
        var strategy = strategy(rule.getAlgorithmType(), clock);
        clock.atMicros(BASE * 1000 + 9_999_001);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        clock.atMicros(BASE * 1000 + 9_999_999);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isFalse();
        clock.atMicros(BASE * 1000 + 10_000_000);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
    }

    @Test
    void ignoresRetainedCountWithAnOlderWindowMarker() {
        var rule = rule(AlgorithmType.FIXED_WINDOW);
        rule.setLimit(1);
        var strategy = strategy(rule.getAlgorithmType(), clock);
        String key = key(rule);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        redis.persist(key); // Exercise marker cleanup independently of Redis expiry.
        at(10_000);
        assertThat(redis.hasKey(key)).isTrue();
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        assertThat(hashLong(key, "count")).isEqualTo(1);
        assertThat(expiry(key)).isEqualTo(BASE + 20_000);
    }
}
