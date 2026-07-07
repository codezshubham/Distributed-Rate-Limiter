package com.systemdesign.ratelimiter.service;

import com.systemdesign.ratelimiter.dto.RateLimitOutcome;
import com.systemdesign.ratelimiter.model.RateLimitAlgorithm;
import com.systemdesign.ratelimiter.model.RateLimitContext;
import com.systemdesign.ratelimiter.model.RateLimitRule;
import com.systemdesign.ratelimiter.service.store.RateLimitStateStore;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class TokenBucketRateLimiter implements RateLimitAlgorithmHandler {

    private final RateLimitStateStore stateStore;
    private final RateLimitKeyBuilder keyBuilder;

    public TokenBucketRateLimiter(RateLimitStateStore stateStore, RateLimitKeyBuilder keyBuilder) {
        this.stateStore = stateStore;
        this.keyBuilder = keyBuilder;
    }

    @Override
    public boolean supports(RateLimitRule rule) {
        return rule.getAlgorithm() == RateLimitAlgorithm.TOKEN_BUCKET;
    }

    @Override
    public RateLimitOutcome evaluate(RateLimitRule rule, RateLimitContext context) {
        return stateStore.tokenBucket(rule, keyBuilder.build("token", rule, context), Instant.now());
    }
}
