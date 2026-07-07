package com.systemdesign.ratelimiter.model;

public record RateLimitContext(
        String clientIp,
        String userId,
        String apiKey,
        String endpoint,
        String method
) {
}
