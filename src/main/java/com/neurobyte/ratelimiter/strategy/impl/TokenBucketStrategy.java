package com.neurobyte.ratelimiter.strategy.impl;

import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import com.neurobyte.ratelimiter.model.*;
import com.neurobyte.ratelimiter.strategy.RateLimitingStrategy;
import com.neurobyte.ratelimiter.util.RateLimitKeyUtil;

@Component
public class TokenBucketStrategy implements RateLimitingStrategy {
    private static final RedisScript<List> SCRIPT = RedisScript.of("""
            local time=redis.call('TIME')
            local now=tonumber(time[1])*1000+math.floor(tonumber(time[2])/1000)
            local rate=tonumber(ARGV[1])
            local capacity=tonumber(ARGV[2])
            local tokens=tonumber(redis.call('HGET',KEYS[1],'tokens') or capacity)
            local last=tonumber(redis.call('HGET',KEYS[1],'last') or now)
            now=math.max(now,last)
            tokens=math.min(capacity,tokens+(now-last)*rate/1000)
            local allowed=0
            if tokens>=1 then tokens=tokens-1 allowed=1 end
            redis.call('HSET',KEYS[1],'tokens',tokens,'last',now)
            redis.call('PEXPIREAT',KEYS[1],now+math.max(1,math.ceil((capacity-tokens)*1000/rate)))
            return {allowed,math.floor(tokens),math.max(1,math.ceil((1-tokens)/rate))}
            """, List.class);
    private final StringRedisTemplate redisTemplate;

    public TokenBucketStrategy(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public boolean supports(AlgorithmType algorithmType) {
        return algorithmType == AlgorithmType.TOKEN_BUCKET;
    }

    @Override
    public RateLimitDecision evaluate(RateLimitRule rule, RequestContext context) {
        List<?> result = redisTemplate.execute(SCRIPT,
                List.of(RateLimitKeyUtil.keyPrefix(rule, context) + ":tb"),
                String.valueOf(rule.getRefillRatePerSecond()), String.valueOf(rule.getBurstCapacity()));
        if (result == null || result.size() != 3) {
            throw new IllegalStateException("Invalid Redis evaluation response");
        }
        boolean allowed = ((Number) result.get(0)).longValue() == 1;
        return RateLimitDecision.builder().ruleId(rule.getRuleId())
                .algorithm(rule.getAlgorithmType().name()).allowed(allowed)
                .remaining(((Number) result.get(1)).longValue())
                .retryAfterSeconds(allowed ? 0 : ((Number) result.get(2)).longValue())
                .message(allowed ? "Request allowed" : "Rate limit exceeded").build();
    }
}
