package com.neurobyte.ratelimiter.strategy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.neurobyte.ratelimiter.config.ControlledRedisTime;
import com.neurobyte.ratelimiter.config.RedisScriptTestSupport;
import com.neurobyte.ratelimiter.model.AlgorithmType;
import com.neurobyte.ratelimiter.model.RequestContext;

class RedisTimeAndAtomicityTest extends RedisScriptTestSupport {
    @ParameterizedTest
    @EnumSource(AlgorithmType.class)
    @Timeout(30)
    void unmodifiedScriptsUseNativeRedisTimeDespiteApplicationClockSkew(AlgorithmType algorithm) {
        var rule = rule(algorithm);
        rule.setLimit(100);
        rule.setBurstCapacity(100L);
        long before = redisNowMillis();
        long windowSeconds = 3600;
        // Pick a near-hour window whose boundary cannot interrupt this short smoke test.
        while (windowSeconds * 1000 - before % (windowSeconds * 1000) < 60_000) {
            windowSeconds++;
        }
        rule.setWindowSizeSeconds(windowSeconds);
        String key = key(rule);
        var first = strategy(algorithm, redis);
        var second = strategy(algorithm, redis);
        for (Instant timestamp : List.of(Instant.EPOCH, Instant.parse("2200-01-01T00:00:00Z"))) {
            var skewed = RequestContext.builder().endpoint(context.getEndpoint()).timestamp(timestamp).build();
            assertThat(first.evaluate(rule, skewed).isAllowed()).isTrue();
            assertThat(second.evaluate(rule, skewed).isAllowed()).isTrue();
        }
        long after = redisNowMillis();
        long window = rule.getWindowSizeSeconds() * 1000;
        switch (algorithm) {
            case FIXED_WINDOW, SLIDING_WINDOW_COUNTER -> {
                long start = hashLong(key, "start");
                assertThat(start).isBetween(before - before % window, after - after % window);
                assertThat(expiry(key)).isEqualTo(start + (algorithm == AlgorithmType.FIXED_WINDOW ? window : 2 * window));
            }
            case SLIDING_WINDOW_LOG -> {
                var scores = redis.opsForZSet().rangeWithScores(key, 0, -1);
                assertThat(scores).hasSize(4);
                scores.forEach(entry -> assertThat(entry.getScore().longValue()).isBetween(before, after));
                long latest = scores.stream().mapToLong(entry -> entry.getScore().longValue()).max().orElseThrow();
                assertThat(expiry(key)).isEqualTo(latest + window);
            }
            case TOKEN_BUCKET -> {
                long last = hashLong(key, "last");
                assertThat(last).isBetween(before, after);
                long fullAt = last + (long) Math.ceil((rule.getBurstCapacity() - tokens(key)) * 1000
                        / rule.getRefillRatePerSecond());
                // Stored decimal tokens may round differently from Lua's in-memory double.
                assertThat(expiry(key)).isBetween(fullAt - 1, fullAt + 1);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(AlgorithmType.class)
    @Timeout(15)
    void nativeRedisExpiryRemovesIdleStateAndNextRequestStartsFresh(AlgorithmType algorithm) {
        var rule = rule(algorithm);
        rule.setLimit(1);
        rule.setWindowSizeSeconds(1);
        rule.setBurstCapacity(1L);
        rule.setRefillRatePerSecond(1.0);
        var strategy = strategy(algorithm, redis); // No TIME substitution or manual deletion.
        String key = key(rule);
        assertThat(strategy.evaluate(rule, context).isAllowed()).isTrue();
        await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(10))
                .until(() -> !Boolean.TRUE.equals(redis.hasKey(key)));
        var next = strategy.evaluate(rule, context);
        assertThat(next.isAllowed()).isTrue();
        assertThat(next.getRemaining()).isZero();
    }

    @ParameterizedTest
    @EnumSource(AlgorithmType.class)
    @Timeout(30)
    void concurrentEvaluatorsOnIndependentConnectionsShareExactlyOneBudget(AlgorithmType algorithm) throws Exception {
        var rule = rule(algorithm);
        rule.setLimit(8);
        rule.setBurstCapacity(8L);
        String key = key(rule);
        var otherFactory = newConnectionFactory();
        var pool = Executors.newFixedThreadPool(16);
        var ready = new CountDownLatch(16);
        var start = new CountDownLatch(1);
        try {
            var otherClock = new ControlledRedisTime(otherFactory, BASE * 1000);
            var first = strategy(algorithm, clock);
            var second = strategy(algorithm, otherClock);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int worker = 0; worker < 16; worker++) {
                var evaluator = worker % 2 == 0 ? first : second;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start gate timed out");
                    int accepted = 0;
                    for (int attempt = 0; attempt < 4; attempt++) {
                        if (evaluator.evaluate(rule, context).isAllowed()) accepted++;
                    }
                    return accepted;
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            int accepted = 0;
            for (Future<Integer> future : futures) accepted += future.get(10, TimeUnit.SECONDS);
            assertThat(accepted).isEqualTo(8);
            assertThat(first.evaluate(rule, context).isAllowed()).isFalse();
            assertThat(second.evaluate(rule, context).isAllowed()).isFalse();
            assertThat(expiry(key)).isGreaterThan(BASE);
            switch (algorithm) {
                case FIXED_WINDOW -> assertThat(hashLong(key, "count")).isEqualTo(66);
                case SLIDING_WINDOW_COUNTER -> assertThat(hashLong(key, "curr")).isEqualTo(8);
                case SLIDING_WINDOW_LOG -> assertThat(redis.opsForZSet().zCard(key)).isEqualTo(8);
                case TOKEN_BUCKET -> assertThat(tokens(key)).isZero();
            }
        } finally {
            start.countDown();
            pool.shutdownNow();
            try {
                pool.awaitTermination(5, TimeUnit.SECONDS);
            } finally {
                otherFactory.destroy();
            }
        }
    }
}
