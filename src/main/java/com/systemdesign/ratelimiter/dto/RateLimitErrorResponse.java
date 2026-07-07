package com.systemdesign.ratelimiter.dto;

public record RateLimitErrorResponse(
        boolean success,
        String message,
        long retryAfterSeconds
) {
}
