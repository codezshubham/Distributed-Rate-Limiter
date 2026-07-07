package com.systemdesign.ratelimiter.dto;

public record RateLimitOutcome(
        boolean matched,
        boolean allowed,
        boolean failOpenApplied,
        String ruleName,
        String algorithm,
        int limit,
        int remaining,
        long resetEpochSeconds,
        long retryAfterSeconds
) {
}
