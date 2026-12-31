package com.hospitalqueue.auth.controller;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.hospitalqueue.auth.dto.LoginRequest;
import com.hospitalqueue.auth.dto.OtpRequestedResponse;
import com.hospitalqueue.auth.dto.RefreshRequest;
import com.hospitalqueue.auth.dto.RequestOtpRequest;
import com.hospitalqueue.auth.dto.TokenResponse;
import com.hospitalqueue.auth.dto.VerifyOtpRequest;
import com.hospitalqueue.auth.security.AuthenticatedUser;
import com.hospitalqueue.auth.security.CurrentUser;
import com.hospitalqueue.auth.service.AuthService;
import com.hospitalqueue.auth.service.OtpService;
import com.hospitalqueue.auth.service.SessionService;

import jakarta.validation.Valid;

/**
 * Sign-in endpoints. Signing in, refreshing and signing out are open to everyone (they prove who you are); {@code /me}
 * needs a valid access token.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final SessionService sessionService;
    private final OtpService otpService;

    public AuthController(AuthService authService, SessionService sessionService, OtpService otpService) {
        this.authService = authService;
        this.sessionService = sessionService;
        this.otpService = otpService;
    }

    /**
     * Signs a staff member in with email and password. 200 with tokens; 400 invalid input; 401 wrong email or password (the
     * same answer for both); 429 while the account is locked after too many failures.
     */
    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request.email(), request.password());
    }

    /**
     * Exchanges a refresh token for new tokens; the old refresh token stops working. 401 for an unknown or expired token, and
     * for a token that was already used (then the whole session is revoked and the user must sign in again).
     */
    @PostMapping("/refresh")
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest request) {
        return sessionService.refresh(request.refreshToken());
    }

    /** Ends the session of the given refresh token. Always 204, also for an unknown token, so it is safe to repeat. */
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@Valid @RequestBody RefreshRequest request) {
        sessionService.logout(request.refreshToken());
    }

    /**
     * Asks for a sign-in code to be sent to a patient's phone. 202 with the same answer for every valid number; 400 for an
     * invalid number; 429 when too many codes were requested; 503 when sending codes is not set up.
     */
    @PostMapping("/otp/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public OtpRequestedResponse requestOtp(@Valid @RequestBody RequestOtpRequest request) {
        return otpService.request(request.phoneNumber());
    }

    /** Signs a patient in with the code. 200 with tokens; 401 for a wrong, expired or already used code. */
    @PostMapping("/otp/verify")
    public TokenResponse verifyOtp(@Valid @RequestBody VerifyOtpRequest request) {
        return otpService.verify(request.phoneNumber(), request.code());
    }

    /** Returns who the access token belongs to; 401 when there is no valid token. */
    @GetMapping("/me")
    public AuthenticatedUser me() {
        return CurrentUser.require();
    }
}
