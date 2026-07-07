package com.systemdesign.ratelimiter.service;

import com.systemdesign.ratelimiter.dto.RateLimitOutcome;
import com.systemdesign.ratelimiter.model.RateLimitAlgorithm;
import com.systemdesign.ratelimiter.model.RateLimitContext;
import com.systemdesign.ratelimiter.model.RateLimitRule;
import com.systemdesign.ratelimiter.service.store.RateLimitStateStore;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class SlidingWindowRateLimiter implements RateLimitAlgorithmHandler {

    private final RateLimitStateStore stateStore;
    private final RateLimitKeyBuilder keyBuilder;

    public SlidingWindowRateLimiter(RateLimitStateStore stateStore, RateLimitKeyBuilder keyBuilder) {
        this.stateStore = stateStore;
        this.keyBuilder = keyBuilder;
    }

    @Override
    public boolean supports(RateLimitRule rule) {
        return rule.getAlgorithm() == RateLimitAlgorithm.SLIDING_WINDOW;
    }

    @Override
    public RateLimitOutcome evaluate(RateLimitRule rule, RateLimitContext context) {
        return stateStore.slidingWindow(rule, keyBuilder.build("sliding", rule, context), Instant.now());
    }
}
