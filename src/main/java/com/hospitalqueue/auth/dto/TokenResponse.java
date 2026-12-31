package com.hospitalqueue.auth.dto;

import com.hospitalqueue.auth.entity.Role;

/**
 * What a successful sign-in or refresh returns.
 *
 * @param accessToken      the short-lived access token; send it as {@code Authorization: Bearer <accessToken>}
 * @param refreshToken     the long-lived refresh token; keep it secret and use it only to get a new access token. Each
 *                         refresh token works once and is replaced by a new one every time.
 * @param tokenType        always {@code Bearer}
 * @param expiresInSeconds how long the access token stays valid
 * @param role             the account's role
 */
public record TokenResponse(String accessToken, String refreshToken, String tokenType, long expiresInSeconds, Role role) {

    /** Never prints the tokens, so they cannot leak through a log line. */
    @Override
    public String toString() {
        return "TokenResponse[accessToken=***, refreshToken=***, tokenType=" + tokenType + ", expiresInSeconds="
                + expiresInSeconds + ", role=" + role + "]";
    }
}
