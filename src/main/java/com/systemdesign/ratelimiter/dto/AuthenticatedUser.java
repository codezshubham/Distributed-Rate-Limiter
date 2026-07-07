package com.systemdesign.ratelimiter.dto;

import java.util.List;

public record AuthenticatedUser(
        String username,
        List<String> roles,
        long expiresAtEpochSeconds
) {
}
