package com.neurobyte.ratelimiter.config;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Test-only clock substitution. All state mutations and expiry commands still run in Redis.
 * Expiry is advanced explicitly because changing TIME in a script cannot change Redis's OS clock.
 * This class is never on the application's runtime classpath.
 */
public final class ControlledRedisTime extends StringRedisTemplate {
    private static final String TIME_CALL = "redis.call('TIME')";
    private static final RedisScript<Long> EXPIRE_DUE = RedisScript.of("""
            local expired = 0
            for _, key in ipairs(KEYS) do
                local deadline = redis.call('PEXPIRETIME', key)
                if deadline >= 0 and deadline <= tonumber(ARGV[1]) then
                    expired = expired + redis.call('PEXPIREAT', key, 0)
                end
            end
            return expired
            """, Long.class);

    private final Set<String> usedKeys = ConcurrentHashMap.newKeySet();
    private volatile long nowMicros;

    public ControlledRedisTime(RedisConnectionFactory factory, long nowMicros) {
        super(factory);
        this.nowMicros = nowMicros;
    }

    public void atMicros(long value) {
        nowMicros = value;
        expireDueKeys();
    }

    public void expireDueKeys() {
        if (!usedKeys.isEmpty()) {
            super.execute(EXPIRE_DUE, List.copyOf(usedKeys), Long.toString(nowMicros / 1000));
        }
    }

    public Set<String> usedKeys() {
        return Set.copyOf(usedKeys);
    }

    @Override
    public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
        String source = script.getScriptAsString();
        if (!source.contains(TIME_CALL) || source.indexOf(TIME_CALL) != source.lastIndexOf(TIME_CALL)) {
            throw new IllegalArgumentException("Expected exactly one Redis TIME call in the production script");
        }
        usedKeys.addAll(keys);
        long snapshot = nowMicros;
        String time = "{'" + snapshot / 1_000_000 + "','" + snapshot % 1_000_000 + "'}";
        RedisScript<T> controlled = RedisScript.of(source.replace(TIME_CALL, time), script.getResultType());
        return super.execute(controlled, keys, args);
    }
}
