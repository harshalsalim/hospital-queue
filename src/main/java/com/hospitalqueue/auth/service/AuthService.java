package com.hospitalqueue.auth.service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.hospitalqueue.auth.dto.TokenResponse;
import com.hospitalqueue.auth.entity.AppUser;
import com.hospitalqueue.auth.repository.AppUserRepository;
import com.hospitalqueue.common.exception.ApiException;

/**
 * Signs staff in with an email and a password and starts their session.
 *
 * <p>Safeguards: a wrong password and an unknown email give the identical answer (401 {@code INVALID_CREDENTIALS}) and take
 * about the same time, because a throw-away hash is checked when the email is unknown; after too many wrong passwords the
 * account is locked for a while (429 {@code TOO_MANY_ATTEMPTS}), and the failures are counted by one atomic update so
 * simultaneous guesses are all counted; accounts without a password (patients) can never sign in here. Passwords and
 * tokens are never logged.
 */
@Service
public class AuthService {

    private static final int BCRYPT_MAX_BYTES = 72;

    private final AppUserRepository userRepository;
    private final SessionService sessionService;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;
    private final int maxFailedLogins;
    private final int lockSeconds;
    private final String dummyHash;

    public AuthService(AppUserRepository userRepository,
                       SessionService sessionService,
                       PasswordEncoder passwordEncoder,
                       Clock clock,
                       @Value("${app.auth.max-failed-logins:5}") int maxFailedLogins,
                       @Value("${app.auth.lock-minutes:15}") int lockMinutes) {
        this.userRepository = userRepository;
        this.sessionService = sessionService;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
        this.maxFailedLogins = maxFailedLogins;
        this.lockSeconds = lockMinutes * 60;
        this.dummyHash = passwordEncoder.encode("not-a-real-password");
    }

    /**
     * Checks the credentials and starts a session.
     *
     * @param email    the account's email, any letter case
     * @param password the password
     * @return the access token and refresh token
     * @throws ApiException 401 {@code INVALID_CREDENTIALS} for an unknown email or a wrong password; 429
     *                      {@code TOO_MANY_ATTEMPTS} while the account is locked
     */
    public TokenResponse login(String email, String password) {
        AppUser user = userRepository.findByEmail(AppUser.normalizeEmail(email)).orElse(null);
        if (user == null || user.getPasswordHash() == null) {
            passwordEncoder.matches(password, dummyHash);
            throw invalidCredentials();
        }
        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(Instant.now(clock))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS",
                    "Too many failed sign-in attempts. Try again later");
        }
        boolean passwordTooLongToCheck = password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES;
        if (passwordTooLongToCheck || !passwordEncoder.matches(password, user.getPasswordHash())) {
            userRepository.recordFailedLogin(user.getId(), maxFailedLogins, lockSeconds);
            throw invalidCredentials();
        }
        userRepository.recordSuccessfulLogin(user.getId());
        return sessionService.startSession(user);
    }

    private static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Email or password is incorrect");
    }
}
