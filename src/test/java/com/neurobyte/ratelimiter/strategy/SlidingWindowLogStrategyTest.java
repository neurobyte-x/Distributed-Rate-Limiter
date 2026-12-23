package com.neurobyte.ratelimiter.strategy;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import com.neurobyte.ratelimiter.config.RedisScriptTestSupport;
import com.neurobyte.ratelimiter.model.AlgorithmType;

class SlidingWindowLogStrategyTest extends RedisScriptTestSupport {
    @Test
    void prunesEntriesAtCutoffButPreservesNewerEntries() {
        var rule = rule(AlgorithmType.SLIDING_WINDOW_LOG);
        var strategy = strategy(rule.getAlgorithmType(), clock);
        String key = key(rule);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        at(1_000);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        at(9_999);
        var blocked = strategy.evaluate(rule, context);
        assertThat(blocked.isAllowed()).isFalse();
        assertThat(blocked.getRetryAfterSeconds()).isEqualTo(1);
        assertThat(redis.opsForZSet().zCard(key)).isEqualTo(2);
        assertThat(expiry(key)).isEqualTo(BASE + 11_000);
        at(10_000);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        assertThat(redis.opsForZSet().rangeByScore(key, Double.NEGATIVE_INFINITY, BASE)).isEmpty();
        assertThat(redis.opsForZSet().count(key, BASE + 1_000, BASE + 1_000)).isEqualTo(1);
        assertThat(redis.opsForZSet().count(key, BASE + 10_000, BASE + 10_000)).isEqualTo(1);
        assertThat(expiry(key)).isEqualTo(BASE + 20_000);
    }

    @Test
    void expiresAfterNewestAcceptedEntryAndDenialsDoNotRefreshDeadline() {
        var rule = rule(AlgorithmType.SLIDING_WINDOW_LOG);
        var strategy = strategy(rule.getAlgorithmType(), clock);
        String key = key(rule);
        at(1_000);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        assertThat(redis.opsForZSet().zCard(key)).isEqualTo(2); // Distinct requests at the same millisecond.
        var accepted = redis.opsForZSet().rangeWithScores(key, 0, -1);
        for (long time : new long[] {1_001, 5_000, 10_999}) {
            at(time);
            assertThat(strategy.evaluate(rule, context).isAllowed()).isFalse();
            assertThat(redis.opsForZSet().rangeWithScores(key, 0, -1)).isEqualTo(accepted);
            assertThat(expiry(key)).isEqualTo(BASE + 11_000);
        }
        at(11_000);
        assertThat(redis.hasKey(key)).isFalse();
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        assertThat(redis.opsForZSet().zCard(key)).isEqualTo(1);
        assertThat(expiry(key)).isEqualTo(BASE + 21_000);
    }

    @Test
    void prunesAllStaleEntriesEvenIfExpiryWasRemoved() {
        var rule = rule(AlgorithmType.SLIDING_WINDOW_LOG);
        var strategy = strategy(rule.getAlgorithmType(), clock);
        String key = key(rule);
        strategy.evaluate(rule, context);
        strategy.evaluate(rule, context);
        redis.persist(key);
        at(10_001);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        assertThat(redis.opsForZSet().zCard(key)).isEqualTo(1);
        assertThat(redis.opsForZSet().count(key, BASE + 10_001, BASE + 10_001)).isEqualTo(1);
    }
}
