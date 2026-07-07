package com.systemdesign.ratelimiter.service;

import com.systemdesign.ratelimiter.dto.RateLimitOutcome;
import com.systemdesign.ratelimiter.model.RateLimitContext;
import com.systemdesign.ratelimiter.model.RateLimitRule;

public interface RateLimitAlgorithmHandler {

    boolean supports(RateLimitRule rule);

    RateLimitOutcome evaluate(RateLimitRule rule, RateLimitContext context);
}
