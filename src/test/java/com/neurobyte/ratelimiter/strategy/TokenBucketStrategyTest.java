package com.neurobyte.ratelimiter.strategy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import org.junit.jupiter.api.Test;
import com.neurobyte.ratelimiter.config.RedisScriptTestSupport;
import com.neurobyte.ratelimiter.model.AlgorithmType;

class TokenBucketStrategyTest extends RedisScriptTestSupport {
    @Test
    void accumulatesFractionalTokensAndBlocksUntilOneTokenIsAvailable() {
        var rule = rule(AlgorithmType.TOKEN_BUCKET);
        var strategy = strategy(rule.getAlgorithmType(), clock);
        String key = key(rule);
        assertThat(strategy.evaluate(rule, context).getRemaining()).isEqualTo(1);
        assertThat(expiry(key)).isEqualTo(BASE + 2_000);
        assertThat(strategy.evaluate(rule, context).getRemaining()).isZero();
        assertThat(tokens(key)).isZero();
        assertThat(expiry(key)).isEqualTo(BASE + 4_000);
        at(500);
        var quarter = strategy.evaluate(rule, context);
        assertThat(quarter.isAllowed()).isFalse();
        assertThat(quarter.getRetryAfterSeconds()).isEqualTo(2);
        assertThat(tokens(key)).isEqualTo(0.25);
        assertThat(expiry(key)).isEqualTo(BASE + 4_000);
        at(1_000);
        assertThat(strategy.evaluate(rule, context).getRetryAfterSeconds()).isEqualTo(1);
        assertThat(tokens(key)).isEqualTo(0.5);
        assertThat(expiry(key)).isEqualTo(BASE + 4_000);
        at(1_500);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isFalse();
        assertThat(tokens(key)).isEqualTo(0.75);
        assertThat(expiry(key)).isEqualTo(BASE + 4_000);
        at(2_000);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        assertThat(tokens(key)).isZero();
        assertThat(expiry(key)).isEqualTo(BASE + 6_000);
    }

    @Test
    void expiresOnlyWhenCompletelyRefilledThenStartsWithFullCapacity() {
        var rule = rule(AlgorithmType.TOKEN_BUCKET);
        var strategy = strategy(rule.getAlgorithmType(), clock);
        String key = key(rule);
        strategy.evaluate(rule, context);
        strategy.evaluate(rule, context);
        at(3_999);
        assertThat(redis.hasKey(key)).isTrue();
        assertThat(expiry(key)).isEqualTo(BASE + 4_000);
        at(4_000);
        assertThat(redis.hasKey(key)).isFalse();
        assertThat(strategy.evaluate(rule, context).getRemaining()).isEqualTo(1);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        assertThat(strategy.evaluate(rule, context).isAllowed()).isFalse();
    }

    @Test
    void capsRefillEvenWhenStateIsRetainedForALongIdlePeriod() {
        var rule = rule(AlgorithmType.TOKEN_BUCKET);
        var strategy = strategy(rule.getAlgorithmType(), clock);
        String key = key(rule);
        strategy.evaluate(rule, context);
        strategy.evaluate(rule, context);
        redis.persist(key);
        at(100_000);
        assertThat(strategy.evaluate(rule, context).getRemaining()).isEqualTo(1);
        assertThat(tokens(key)).isEqualTo(1.0);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        assertThat(strategy.evaluate(rule, context).isAllowed()).isFalse();
    }

    @Test
    void roundsExpiryUpAndWaitsForMillisecondPrecision() {
        var rule = rule(AlgorithmType.TOKEN_BUCKET);
        rule.setBurstCapacity(1L);
        rule.setRefillRatePerSecond(3.0);
        var strategy = strategy(rule.getAlgorithmType(), clock);
        String key = key(rule);
        strategy.evaluate(rule, context);
        assertThat(expiry(key)).isEqualTo(BASE + 334);
        clock.atMicros(BASE * 1000 + 999);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isFalse();
        assertThat(tokens(key)).isZero();
        at(333);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isFalse();
        assertThat(tokens(key)).isCloseTo(0.999, within(1e-12));
        assertThat(expiry(key)).isEqualTo(BASE + 334);
        at(334);
        assertThat(redis.hasKey(key)).isFalse();
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
    }

    @Test
    void clockRollbackDoesNotCreditTheSameElapsedTimeTwice() {
        var rule = rule(AlgorithmType.TOKEN_BUCKET);
        var strategy = strategy(rule.getAlgorithmType(), clock);
        String key = key(rule);
        at(1_000);
        strategy.evaluate(rule, context);
        strategy.evaluate(rule, context);
        at(500);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isFalse();
        assertThat(hashLong(key, "last")).isEqualTo(BASE + 1_000);
        assertThat(tokens(key)).isZero();
        assertThat(expiry(key)).isEqualTo(BASE + 5_000);
        at(1_000);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isFalse();
        at(2_000);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isFalse();
        assertThat(tokens(key)).isEqualTo(0.5);
    }
}
