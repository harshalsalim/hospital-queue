package com.hospitalqueue.auth.security;

import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.hospitalqueue.common.exception.ApiException;

/** Reads who is making the current request. Services use this instead of trusting ids sent in request bodies. */
public final class CurrentUser {

    private CurrentUser() {
    }

    /** The signed-in user of this request, if any. */
    public static Optional<AuthenticatedUser> find() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return Optional.of(user);
        }
        return Optional.empty();
    }

    /**
     * The signed-in user of this request.
     *
     * @throws ApiException 401 {@code UNAUTHENTICATED} when nobody is signed in
     */
    public static AuthenticatedUser require() {
        return find().orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED",
                "Authentication is required"));
    }
}
