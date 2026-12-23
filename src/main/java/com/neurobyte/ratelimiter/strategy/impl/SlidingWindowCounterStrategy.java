package com.neurobyte.ratelimiter.strategy.impl;

import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import com.neurobyte.ratelimiter.model.*;
import com.neurobyte.ratelimiter.strategy.RateLimitingStrategy;
import com.neurobyte.ratelimiter.util.RateLimitKeyUtil;

@Component
public class SlidingWindowCounterStrategy implements RateLimitingStrategy {
    private static final RedisScript<List> SCRIPT = RedisScript.of("""
            local time=redis.call('TIME')
            local now=tonumber(time[1])*1000+math.floor(tonumber(time[2])/1000)
            local w=tonumber(ARGV[1])*1000
            local limit=tonumber(ARGV[2])
            local start=now-now%w
            local old=tonumber(redis.call('HGET',KEYS[1],'start') or '-1')
            local curr=tonumber(redis.call('HGET',KEYS[1],'curr') or '0')
            local prev=tonumber(redis.call('HGET',KEYS[1],'prev') or '0')
            if old~=start then
              if old==start-w then prev=curr else prev=0 end
              curr=0
            end
            local effective=curr+math.floor(prev*(start+w-now)/w)
            local allowed=0
            if effective<limit then curr=curr+1 effective=effective+1 allowed=1 end
            redis.call('HSET',KEYS[1],'start',start,'curr',curr,'prev',prev)
            local expiry=start+w
            if curr>0 then expiry=start+2*w end
            redis.call('PEXPIREAT',KEYS[1],expiry)
            return {allowed,math.max(0,limit-effective),math.ceil((start+w-now)/1000)}
            """, List.class);
    private final StringRedisTemplate redisTemplate;

    public SlidingWindowCounterStrategy(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public boolean supports(AlgorithmType algorithmType) {
        return algorithmType == AlgorithmType.SLIDING_WINDOW_COUNTER;
    }

    @Override
    public RateLimitDecision evaluate(RateLimitRule rule, RequestContext context) {
        List<?> result = redisTemplate.execute(SCRIPT,
                List.of(RateLimitKeyUtil.keyPrefix(rule, context) + ":swc"),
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
