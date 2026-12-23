package com.neurobyte.ratelimiter.config;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import com.neurobyte.ratelimiter.model.AlgorithmType;
import com.neurobyte.ratelimiter.model.RateLimitRule;
import com.neurobyte.ratelimiter.model.RequestContext;
import com.neurobyte.ratelimiter.model.ScopeType;
import com.neurobyte.ratelimiter.strategy.RateLimitingStrategy;
import com.neurobyte.ratelimiter.strategy.impl.FixedWindowStrategy;
import com.neurobyte.ratelimiter.strategy.impl.SlidingWindowCounterStrategy;
import com.neurobyte.ratelimiter.strategy.impl.SlidingWindowLogStrategy;
import com.neurobyte.ratelimiter.strategy.impl.TokenBucketStrategy;
import com.neurobyte.ratelimiter.util.RateLimitKeyUtil;

/** Connects directly to the test container; no cached Spring context or shared FLUSHALL. */
public abstract class RedisScriptTestSupport extends RedisIntegrationTestBase {
    protected static final long BASE = 4_102_444_800_000L; // 2100-01-01, aligned to 10s windows
    protected final RequestContext context = RequestContext.builder().endpoint("/milestone-3").build();
    protected StringRedisTemplate redis;
    protected ControlledRedisTime clock;
    private LettuceConnectionFactory connectionFactory;
    private final Set<String> cleanupKeys = new HashSet<>();

    @BeforeEach
    void connectToCurrentContainer() {
        connectionFactory = newConnectionFactory();
        redis = new StringRedisTemplate(connectionFactory);
        clock = new ControlledRedisTime(connectionFactory, BASE * 1000);
    }

    protected LettuceConnectionFactory newConnectionFactory() {
        var factory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        factory.afterPropertiesSet();
        return factory;
    }

    @AfterEach
    void cleanupRuntimeState() {
        if (redis == null) return;
        try {
            cleanupKeys.addAll(clock.usedKeys());
            if (!cleanupKeys.isEmpty()) redis.delete(cleanupKeys);
        } finally {
            connectionFactory.destroy();
        }
    }

    protected void at(long offsetMillis) {
        clock.atMicros((BASE + offsetMillis) * 1000);
    }

    protected RateLimitRule rule(AlgorithmType algorithm) {
        return RateLimitRule.builder().ruleId(UUID.randomUUID().toString())
                .runtimeGeneration(UUID.randomUUID().toString()).algorithmType(algorithm)
                .scopeType(ScopeType.GLOBAL).windowSizeSeconds(10).limit(2)
                .burstCapacity(2L).refillRatePerSecond(0.5).enabled(true).build();
    }

    protected RateLimitingStrategy strategy(AlgorithmType algorithm, StringRedisTemplate template) {
        return switch (algorithm) {
            case FIXED_WINDOW -> new FixedWindowStrategy(template);
            case SLIDING_WINDOW_LOG -> new SlidingWindowLogStrategy(template);
            case SLIDING_WINDOW_COUNTER -> new SlidingWindowCounterStrategy(template);
            case TOKEN_BUCKET -> new TokenBucketStrategy(template);
        };
    }

    protected String key(RateLimitRule rule) {
        String suffix = switch (rule.getAlgorithmType()) {
            case FIXED_WINDOW -> ":fw";
            case SLIDING_WINDOW_LOG -> ":swl";
            case SLIDING_WINDOW_COUNTER -> ":swc";
            case TOKEN_BUCKET -> ":tb";
        };
        String key = RateLimitKeyUtil.keyPrefix(rule, context) + suffix;
        cleanupKeys.add(key);
        return key;
    }

    protected long expiry(String key) {
        return redis.execute(RedisScript.of("return redis.call('PEXPIRETIME', KEYS[1])", Long.class),
                List.of(key));
    }

    protected long hashLong(String key, String field) {
        return Long.parseLong((String) redis.opsForHash().get(key, field));
    }

    protected double tokens(String key) {
        return Double.parseDouble((String) redis.opsForHash().get(key, "tokens"));
    }

    protected long redisNowMillis() {
        return redis.execute(RedisScript.of("""
                local t = redis.call('TIME')
                return tonumber(t[1])*1000 + math.floor(tonumber(t[2])/1000)
                """, Long.class), List.of());
    }
}
