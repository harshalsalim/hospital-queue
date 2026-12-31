package com.hospitalqueue.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for exchanging a refresh token for new tokens, and for signing out.
 *
 * @param refreshToken the refresh token received at sign-in or at the last refresh
 */
public record RefreshRequest(
        @NotBlank(message = "refreshToken is required")
        @Size(max = 200, message = "refreshToken is too long")
        String refreshToken) {

    /** Never prints the token. */
    @Override
    public String toString() {
        return "RefreshRequest[refreshToken=***]";
    }
}
