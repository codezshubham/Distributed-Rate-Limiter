package com.systemdesign.ratelimiter.dto;

import java.time.Instant;

public record RateLimitRequest(
        String clientId,
        String path,
        Instant requestTime
) {
}
