package com.neurobyte.ratelimiter.strategy;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import com.neurobyte.ratelimiter.config.RedisScriptTestSupport;
import com.neurobyte.ratelimiter.model.AlgorithmType;

class SlidingWindowCounterStrategyTest extends RedisScriptTestSupport {
    @Test
    void rotatesAtExactBoundaryAndWeightsAtMillisecondPrecision() {
        var rule = rule(AlgorithmType.SLIDING_WINDOW_COUNTER);
        var strategy = strategy(rule.getAlgorithmType(), clock);
        String key = key(rule);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        assertThat(expiry(key)).isEqualTo(BASE + 20_000);
        at(9_999);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isFalse();
        assertThat(hashLong(key, "curr")).isEqualTo(2);
        assertThat(expiry(key)).isEqualTo(BASE + 20_000);
        at(10_000);
        var boundary = strategy.evaluate(rule, context);
        assertThat(boundary.isAllowed()).isFalse();
        assertThat(boundary.getRetryAfterSeconds()).isEqualTo(10);
        assertThat(hashLong(key, "start")).isEqualTo(BASE + 10_000);
        assertThat(hashLong(key, "prev")).isEqualTo(2);
        assertThat(hashLong(key, "curr")).isZero();
        assertThat(expiry(key)).isEqualTo(BASE + 20_000);
        at(10_001);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue(); // floor(2 * .9999) == 1
        assertThat(hashLong(key, "curr")).isEqualTo(1);
        assertThat(expiry(key)).isEqualTo(BASE + 30_000);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isFalse();
        assertThat(hashLong(key, "curr")).isEqualTo(1);
        assertThat(expiry(key)).isEqualTo(BASE + 30_000);
        at(20_000);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        assertThat(hashLong(key, "prev")).isEqualTo(1);
        assertThat(hashLong(key, "curr")).isEqualTo(1);
    }

    @Test
    void previousOnlyStateExpiresWhenItsContributionEnds() {
        var rule = rule(AlgorithmType.SLIDING_WINDOW_COUNTER);
        var strategy = strategy(rule.getAlgorithmType(), clock);
        String key = key(rule);
        strategy.evaluate(rule, context);
        strategy.evaluate(rule, context);
        at(10_000);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isFalse();
        assertThat(expiry(key)).isEqualTo(BASE + 20_000);
        at(19_999);
        assertThat(redis.hasKey(key)).isTrue();
        at(20_000);
        assertThat(redis.hasKey(key)).isFalse();
        assertThat(strategy.evaluate(rule, context).getRemaining()).isEqualTo(1);
        assertThat(hashLong(key, "prev")).isZero();
    }

    @Test
    void skipsInactiveWindowsWithoutReusingStaleCurrentOrPreviousCounts() {
        var rule = rule(AlgorithmType.SLIDING_WINDOW_COUNTER);
        var strategy = strategy(rule.getAlgorithmType(), clock);
        String key = key(rule);
        strategy.evaluate(rule, context);
        strategy.evaluate(rule, context);
        redis.opsForHash().put(key, "prev", "100");
        redis.persist(key);
        at(30_000);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        assertThat(hashLong(key, "prev")).isZero();
        assertThat(hashLong(key, "curr")).isEqualTo(1);
        assertThat(hashLong(key, "start")).isEqualTo(BASE + 30_000);
        assertThat(expiry(key)).isEqualTo(BASE + 50_000);
    }
}
