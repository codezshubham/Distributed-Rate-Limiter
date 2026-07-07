package com.systemdesign.ratelimiter.service.store;

import com.systemdesign.ratelimiter.dto.RateLimitOutcome;
import com.systemdesign.ratelimiter.model.RateLimitRule;

import java.time.Instant;

public interface RateLimitStateStore {

    RateLimitOutcome tokenBucket(RateLimitRule rule, String key, Instant now);

    RateLimitOutcome slidingWindow(RateLimitRule rule, String key, Instant now);
}
