package com.systemdesign.ratelimiter.dto;

import jakarta.validation.constraints.NotBlank;

public record SendOtpRequest(
        @NotBlank String destination
) {
}
