package com.hospitalqueue.auth.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.hospitalqueue.auth.dto.TokenResponse;
import com.hospitalqueue.auth.entity.AppUser;
import com.hospitalqueue.auth.entity.RefreshToken;
import com.hospitalqueue.auth.repository.AppUserRepository;
import com.hospitalqueue.auth.repository.RefreshTokenRepository;
import com.hospitalqueue.auth.security.AuthenticatedUser;
import com.hospitalqueue.auth.security.JwtService;
import com.hospitalqueue.common.exception.ApiException;

/**
 * Starts, renews and ends sessions: an access token (15 minutes) plus a refresh token (days) per sign-in.
 *
 * <p>Refresh tokens are random 256-bit values; only their SHA-256 hash is stored. Each refresh token works exactly once: using
 * it revokes it and issues a replacement in the same family, atomically, so two simultaneous requests with the same token
 * cannot both succeed. If a token that was already used or revoked is presented again, someone may have stolen it, so the
 * whole family is revoked and the user must sign in again. Tokens are never logged.
 */
@Service
public class SessionService {

    private static final int TOKEN_BYTES = 32;

    private final JwtService jwtService;
    private final RefreshTokenRepository tokenRepository;
    private final AppUserRepository userRepository;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final Duration refreshTokenLifetime;
    private final SecureRandom random = new SecureRandom();

    public SessionService(JwtService jwtService,
                          RefreshTokenRepository tokenRepository,
                          AppUserRepository userRepository,
                          TransactionTemplate transactionTemplate,
                          Clock clock,
                          @Value("${app.auth.refresh-token-days:14}") long refreshTokenDays) {
        this.jwtService = jwtService;
        this.tokenRepository = tokenRepository;
        this.userRepository = userRepository;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
        this.refreshTokenLifetime = Duration.ofDays(refreshTokenDays);
    }

    /**
     * Starts a new session for a user who has just proved who they are.
     *
     * @param user the account
     * @return the access token and a fresh refresh token
     */
    public TokenResponse startSession(AppUser user) {
        return issue(user, UUID.randomUUID());
    }

    /**
     * Exchanges a refresh token for a new access token and a new refresh token. The old refresh token stops working.
     *
     * @param refreshToken the refresh token text
     * @return new tokens in the same session family
     * @throws ApiException 401 {@code INVALID_REFRESH_TOKEN} for an unknown, expired or orphaned token; 401
     *                      {@code REFRESH_TOKEN_REUSED} when the token was already used or revoked (its whole family is then revoked)
     */
    public TokenResponse refresh(String refreshToken) {
        RefreshToken stored = tokenRepository.findByTokenHash(hash(refreshToken))
                .orElseThrow(SessionService::invalidRefreshToken);
        if (stored.getRevokedAt() != null) {
            tokenRepository.revokeFamily(stored.getFamilyId());
            throw reused();
        }
        if (!stored.getExpiresAt().isAfter(Instant.now(clock))) {
            throw invalidRefreshToken();
        }
        AppUser user = userRepository.findById(stored.getUserId()).orElseThrow(SessionService::invalidRefreshToken);

        TokenResponse renewed = transactionTemplate.execute(status ->
                tokenRepository.revoke(stored.getId()) == 1 ? issue(user, stored.getFamilyId()) : null);
        if (renewed == null) {
            // Another request used this token between our check and now.
            tokenRepository.revokeFamily(stored.getFamilyId());
            throw reused();
        }
        return renewed;
    }

    /**
     * Ends a session by revoking the refresh token's whole family. Safe to repeat; an unknown token is ignored.
     *
     * @param refreshToken the refresh token text
     */
    public void logout(String refreshToken) {
        tokenRepository.findByTokenHash(hash(refreshToken))
                .ifPresent(stored -> tokenRepository.revokeFamily(stored.getFamilyId()));
    }

    /** SHA-256 of the token text as 64 hex characters: the only form in which a refresh token is stored. */
    static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is not available", impossible);
        }
    }

    private TokenResponse issue(AppUser user, UUID familyId) {
        AuthenticatedUser principal = new AuthenticatedUser(user.getId(), user.getRole(), user.getHospitalId(),
                user.getPharmacyId(), user.getPatientId(), user.getDoctorId());
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String refreshToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        tokenRepository.save(new RefreshToken(user.getId(), familyId, hash(refreshToken),
                Instant.now(clock).plus(refreshTokenLifetime)));
        return new TokenResponse(jwtService.issueAccessToken(principal), refreshToken, "Bearer",
                jwtService.accessTokenSeconds(), user.getRole());
    }

    private static ApiException invalidRefreshToken() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "The refresh token is not valid");
    }

    private static ApiException reused() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "REFRESH_TOKEN_REUSED",
                "This refresh token was already used or revoked. Sign in again");
    }
}
