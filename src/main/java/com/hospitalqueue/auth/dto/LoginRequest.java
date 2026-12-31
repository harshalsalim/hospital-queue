package com.hospitalqueue.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for signing in with email and password (staff accounts).
 *
 * @param email    the account's email, any letter case
 * @param password the password; at most 72 characters (the limit of BCrypt)
 */
public record LoginRequest(
        @NotBlank(message = "email is required")
        @Size(max = 255, message = "email must be at most 255 characters")
        String email,

        @NotBlank(message = "password is required")
        @Size(max = 72, message = "password must be at most 72 characters")
        String password) {

    /** Never prints the password, so it cannot leak through a log line or an error report. */
    @Override
    public String toString() {
        return "LoginRequest[email=" + email + ", password=***]";
    }
}
