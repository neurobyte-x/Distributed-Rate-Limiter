package com.neurobyte.ratelimiter.strategy.impl;

import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import com.neurobyte.ratelimiter.model.*;
import com.neurobyte.ratelimiter.strategy.RateLimitingStrategy;
import com.neurobyte.ratelimiter.util.RateLimitKeyUtil;

@Component
public class SlidingWindowLogStrategy implements RateLimitingStrategy {
    private static final RedisScript<List> SCRIPT = RedisScript.of("""
            local time=redis.call('TIME')
            local now=tonumber(time[1])*1000+math.floor(tonumber(time[2])/1000)
            local w=tonumber(ARGV[1])*1000
            local limit=tonumber(ARGV[2])
            redis.call('ZREMRANGEBYSCORE',KEYS[1],'-inf',now-w)
            local count=redis.call('ZCARD',KEYS[1])
            local allowed=0
            if count<limit then
             redis.call('ZADD',KEYS[1],now,ARGV[3])
             count=count+1 allowed=1
            end
            local latest=redis.call('ZRANGE',KEYS[1],-1,-1,'WITHSCORES')
            if latest[2] then redis.call('PEXPIREAT',KEYS[1],tonumber(latest[2])+w) end
            local oldest=redis.call('ZRANGE',KEYS[1],0,0,'WITHSCORES')
            local retry=0
            if allowed==0 then retry=math.max(1,math.ceil((tonumber(oldest[2])+w-now)/1000)) end
            return {allowed,math.max(0,limit-count),retry}
            """, List.class);
    private final StringRedisTemplate redisTemplate;

    public SlidingWindowLogStrategy(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public boolean supports(AlgorithmType algorithmType) {
        return algorithmType == AlgorithmType.SLIDING_WINDOW_LOG;
    }

    @Override
    public RateLimitDecision evaluate(RateLimitRule rule, RequestContext context) {
        List<?> result = redisTemplate.execute(SCRIPT,
                List.of(RateLimitKeyUtil.keyPrefix(rule, context) + ":swl"),
                String.valueOf(rule.getWindowSizeSeconds()), String.valueOf(rule.getLimit()), java.util.UUID.randomUUID().toString());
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
