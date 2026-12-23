package com.neurobyte.ratelimiter.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.neurobyte.ratelimiter.config.RedisScriptTestSupport;
import com.neurobyte.ratelimiter.exception.InvalidRuleException;
import com.neurobyte.ratelimiter.exception.RuleNotFoundException;
import com.neurobyte.ratelimiter.model.AlgorithmType;
import com.neurobyte.ratelimiter.model.RateLimitRule;
import com.neurobyte.ratelimiter.repository.RedisRateLimitRuleRepository;
import com.neurobyte.ratelimiter.service.impl.RateLimitServiceImpl;
import com.neurobyte.ratelimiter.service.impl.RuleServiceImpl;
import com.neurobyte.ratelimiter.strategy.RateLimitingStrategyFactory;

class RuleLifecycleIntegrationTest extends RedisScriptTestSupport {
    private final List<String> createdRuleIds = new ArrayList<>();
    private RedisRateLimitRuleRepository repository;
    private RuleServiceImpl rules;
    private RateLimitServiceImpl limiter;

    @BeforeEach
    void createServicesUsingRealRedisRepository() {
        repository = new RedisRateLimitRuleRepository(redis, new ObjectMapper());
        rules = new RuleServiceImpl(repository);
        limiter = new RateLimitServiceImpl(rules, new RateLimitingStrategyFactory(
                Arrays.stream(AlgorithmType.values()).map(type -> strategy(type, clock)).toList()));
    }

    @AfterEach
    void deleteOnlyRulesCreatedByThisTest() {
        if (repository != null) createdRuleIds.forEach(repository::deleteById);
    }

    @ParameterizedTest
    @EnumSource(AlgorithmType.class)
    void configurationChangeAndRevertingItNeverReuseAnExhaustedGeneration(AlgorithmType algorithm) {
        var original = create(algorithm);
        String originalKey = key(original);
        exhaustBudget(2);
        long originalExpiry = expiry(originalKey);

        var update = rules.getRule(original.getRuleId());
        update.setLimit(3);
        update.setBurstCapacity(3L);
        update.setWindowSizeSeconds(20);
        update.setRefillRatePerSecond(1.0);
        var changed = rules.updateRule(original.getRuleId(), update);
        assertThat(changed.getRuleId()).isEqualTo(original.getRuleId());
        assertThat(changed.getRuntimeGeneration()).isNotEqualTo(original.getRuntimeGeneration());
        assertThat(rules.getRule(changed.getRuleId())).isEqualTo(changed);
        String changedKey = key(changed);
        assertThat(changedKey).isNotEqualTo(originalKey);
        exhaustBudget(3);
        assertThat(expiry(originalKey)).isEqualTo(originalExpiry);
        assertThat(redis.hasKey(originalKey)).isTrue();
        assertThat(redis.hasKey(changedKey)).isTrue();

        // Reverting configuration gets a third generation; a configuration hash alone would not.
        var reverted = rules.updateRule(original.getRuleId(), rule(algorithm));
        assertThat(reverted.getRuntimeGeneration())
                .isNotIn(original.getRuntimeGeneration(), changed.getRuntimeGeneration());
        assertThat(key(reverted)).isNotIn(originalKey, changedKey);
        exhaustBudget(2);
    }

    @ParameterizedTest
    @EnumSource(AlgorithmType.class)
    void noOpUpdateResetsQuotaAndLateOldSnapshotCannotConsumeNewQuota(AlgorithmType algorithm) {
        var original = create(algorithm);
        String oldKey = key(original);
        exhaustBudget(2);
        long oldExpiry = expiry(oldKey);
        var updated = rules.updateRule(original.getRuleId(), rules.getRule(original.getRuleId()));
        assertThat(updated).usingRecursiveComparison().ignoringFields("runtimeGeneration").isEqualTo(original);
        assertThat(updated.getRuntimeGeneration()).isNotEqualTo(original.getRuntimeGeneration());
        assertThat(rules.getRule(updated.getRuleId()).getRuntimeGeneration()).isEqualTo(updated.getRuntimeGeneration());
        String newKey = key(updated);
        assertThat(newKey).isNotEqualTo(oldKey);

        // An in-flight old snapshot still uses the old bucket, never the new one.
        assertThat(strategy(algorithm, clock).evaluate(original, context).isAllowed()).isFalse();
        assertThat(expiry(oldKey)).isEqualTo(oldExpiry);
        exhaustBudget(2);
        assertThat(redis.hasKey(newKey)).isTrue();
    }

    @ParameterizedTest
    @EnumSource(AlgorithmType.class)
    void deletionStopsEnforcementAndOrphanStateExpiresWithoutAResetApi(AlgorithmType algorithm) {
        var original = create(algorithm);
        String oldKey = key(original);
        exhaustBudget(2);
        long deadline = expiry(oldKey);
        rules.deleteRule(original.getRuleId());
        assertThat(repository.findById(original.getRuleId())).isEmpty();
        assertThatThrownBy(() -> rules.getRule(original.getRuleId())).isInstanceOf(RuleNotFoundException.class);
        var noRule = limiter.check(context);
        assertThat(noRule.isAllowed()).isTrue();
        assertThat(noRule.getAlgorithmUsed()).isEqualTo("NONE");
        assertThat(noRule.getDecisions()).isEmpty();
        assertThat(redis.hasKey(oldKey)).isTrue();
        assertThat(expiry(oldKey)).isEqualTo(deadline);
        at(deadline - BASE - 1);
        assertThat(redis.hasKey(oldKey)).isTrue();
        at(deadline - BASE);
        assertThat(redis.hasKey(oldKey)).isFalse();
        var recreated = create(algorithm);
        assertThat(recreated.getRuleId()).isNotEqualTo(original.getRuleId());
        assertThat(key(recreated)).isNotEqualTo(oldKey);
        exhaustBudget(2);
    }

    @ParameterizedTest
    @EnumSource(AlgorithmType.class)
    void algorithmChangeUsesNewStateAndPreservesOldKeysExpiry(AlgorithmType originalType) {
        var original = create(originalType);
        String oldKey = key(original);
        exhaustBudget(2);
        long oldExpiry = expiry(oldKey);
        var nextType = AlgorithmType.values()[(originalType.ordinal() + 1) % AlgorithmType.values().length];
        var updated = rules.updateRule(original.getRuleId(), rule(nextType));
        assertThat(updated.getRuntimeGeneration()).isNotEqualTo(original.getRuntimeGeneration());
        String newKey = key(updated);
        assertThat(newKey).isNotEqualTo(oldKey);
        exhaustBudget(2);
        assertThat(expiry(oldKey)).isEqualTo(oldExpiry);
        assertThat(redis.hasKey(newKey)).isTrue();
    }

    @Test
    void failedUpdatePreservesStoredConfigurationGenerationAndQuota() {
        var original = create(AlgorithmType.FIXED_WINDOW);
        exhaustBudget(2);
        var invalid = rules.getRule(original.getRuleId());
        invalid.setLimit(0);
        assertThatThrownBy(() -> rules.updateRule(original.getRuleId(), invalid))
                .isInstanceOf(InvalidRuleException.class);
        assertThat(rules.getRule(original.getRuleId())).isEqualTo(original);
        assertThat(limiter.check(context).isAllowed()).isFalse();
    }

    @Test
    void legacyRecordWithoutGenerationStillLoadsAndUpdateIsolatesItsState() {
        var legacy = rule(AlgorithmType.FIXED_WINDOW);
        legacy.setRuntimeGeneration(null);
        createdRuleIds.add(legacy.getRuleId());
        repository.save(legacy);
        assertThat(rules.getRule(legacy.getRuleId()).getRuntimeGeneration()).isNull();
        String oldKey = key(legacy);
        exhaustBudget(2);
        var updated = rules.updateRule(legacy.getRuleId(), rules.getRule(legacy.getRuleId()));
        assertThat(updated.getRuntimeGeneration()).isNotBlank();
        assertThat(key(updated)).isNotEqualTo(oldKey);
        exhaustBudget(2);
    }

    private RateLimitRule create(AlgorithmType algorithm) {
        var request = rule(algorithm);
        String callerGeneration = request.getRuntimeGeneration();
        var created = rules.createRule(request);
        createdRuleIds.add(created.getRuleId());
        assertThat(created.getRuntimeGeneration()).isNotBlank().isNotEqualTo(callerGeneration);
        assertThat(UUID.fromString(created.getRuntimeGeneration())).isNotNull();
        assertThat(rules.getRule(created.getRuleId())).isEqualTo(created);
        return created;
    }

    private void exhaustBudget(int capacity) {
        for (int i = 0; i < capacity; i++) {
            assertThat(limiter.check(context).isAllowed()).as("request %s of %s", i + 1, capacity).isTrue();
        }
        assertThat(limiter.check(context).isAllowed()).isFalse();
    }
}
