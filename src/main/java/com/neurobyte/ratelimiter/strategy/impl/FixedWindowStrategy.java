package com.neurobyte.ratelimiter.strategy.impl;

import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import com.neurobyte.ratelimiter.model.*;
import com.neurobyte.ratelimiter.strategy.RateLimitingStrategy;
import com.neurobyte.ratelimiter.util.RateLimitKeyUtil;

@Component
public class FixedWindowStrategy implements RateLimitingStrategy {
    private static final RedisScript<List> SCRIPT = RedisScript.of("""
            local time=redis.call('TIME')
            local now=tonumber(time[1])*1000+math.floor(tonumber(time[2])/1000)
            local w=tonumber(ARGV[1])*1000
            local limit=tonumber(ARGV[2])
            local start=now-now%w
            local old=tonumber(redis.call('HGET',KEYS[1],'start') or '-1')
            local count=tonumber(redis.call('HGET',KEYS[1],'count') or '0')
            if old~=start then count=0 end
            count=count+1
            redis.call('HSET',KEYS[1],'start',start,'count',count)
            redis.call('PEXPIREAT',KEYS[1],start+w)
            local allowed=0
            if count<=limit then allowed=1 end
            return {allowed,math.max(0,limit-count),math.ceil((start+w-now)/1000)}
            """, List.class);
    private final StringRedisTemplate redisTemplate;

    public FixedWindowStrategy(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public boolean supports(AlgorithmType algorithmType) {
        return algorithmType == AlgorithmType.FIXED_WINDOW;
    }

    @Override
    public RateLimitDecision evaluate(RateLimitRule rule, RequestContext context) {
        List<?> result = redisTemplate.execute(SCRIPT,
                List.of(RateLimitKeyUtil.keyPrefix(rule, context) + ":fw"),
                String.valueOf(rule.getWindowSizeSeconds()), String.valueOf(rule.getLimit()));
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
