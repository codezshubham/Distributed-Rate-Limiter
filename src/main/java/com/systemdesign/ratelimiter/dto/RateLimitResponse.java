package com.systemdesign.ratelimiter.dto;

public record RateLimitResponse(
        boolean allowed,
        int limit,
        int remaining,
        long resetEpochSeconds,
        long retryAfterSeconds
) {
}
