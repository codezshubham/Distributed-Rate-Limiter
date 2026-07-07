package com.systemdesign.ratelimiter.dto;

import java.util.List;

public record AuthResponse(
        boolean success,
        String message,
        String token,
        List<String> roles,
        long expiresAtEpochSeconds
) {
}
