package com.systemdesign.ratelimiter.service;

import com.systemdesign.ratelimiter.dto.RateLimitOutcome;
import com.systemdesign.ratelimiter.model.RateLimitContext;

public interface RateLimiterService {

    RateLimitOutcome evaluate(RateLimitContext context);
}
