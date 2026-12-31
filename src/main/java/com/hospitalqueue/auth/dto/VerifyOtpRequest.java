package com.hospitalqueue.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Request body for signing in with the code received by phone.
 *
 * @param phoneNumber the same number the code was requested for
 * @param code        the six-digit code
 */
public record VerifyOtpRequest(
        @NotBlank(message = "phoneNumber is required")
        @Size(max = 20, message = "phoneNumber must be at most 20 characters")
        String phoneNumber,

        @NotBlank(message = "code is required")
        @Pattern(regexp = "\\d{6}", message = "code must be 6 digits")
        String code) {

    /** Never prints the code. */
    @Override
    public String toString() {
        return "VerifyOtpRequest[phoneNumber=" + phoneNumber + ", code=***]";
    }
}
