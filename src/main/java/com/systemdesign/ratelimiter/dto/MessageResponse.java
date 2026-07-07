package com.systemdesign.ratelimiter.dto;

public record MessageResponse(
        boolean success,
        String message
) {
}
