package com.hospitalqueue.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for asking for a sign-in code by phone.
 *
 * @param phoneNumber the patient's Indian mobile number, with or without +91
 */
public record RequestOtpRequest(
        @NotBlank(message = "phoneNumber is required")
        @Size(max = 20, message = "phoneNumber must be at most 20 characters")
        String phoneNumber) {
}
