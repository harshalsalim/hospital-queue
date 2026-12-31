package com.hospitalqueue.auth.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.hospitalqueue.auth.dto.OtpRequestedResponse;
import com.hospitalqueue.auth.dto.TokenResponse;
import com.hospitalqueue.auth.entity.Role;
import com.hospitalqueue.auth.security.AuthenticatedUser;
import com.hospitalqueue.auth.service.AuthService;
import com.hospitalqueue.auth.service.OtpService;
import com.hospitalqueue.auth.service.SessionService;
import com.hospitalqueue.common.exception.ApiException;
import com.hospitalqueue.common.exception.GlobalExceptionHandler;

/**
 * API tests for {@link AuthController} together with {@link GlobalExceptionHandler}. The services are faked and no Spring
 * context starts. The real security chain (token filter, 401 JSON) is tested in AuthIntegrationTest.
 */
@ExtendWith(MockitoExtension.class)
class AuthControllerTest {

    private static final String LOGIN_BODY = "{\"email\":\"staff@example.test\",\"password\":\"correct-horse-battery\"}";
    private static final TokenResponse TOKENS = new TokenResponse("the.access.token", "the-refresh-token", "Bearer", 900, Role.DOCTOR);

    @Mock
    private AuthService authService;

    @Mock
    private SessionService sessionService;

    @Mock
    private OtpService otpService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new AuthController(authService, sessionService, otpService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    // ---- login ----

    @Test
    void login_returns200WithBothTokens() throws Exception {
        when(authService.login("staff@example.test", "correct-horse-battery")).thenReturn(TOKENS);

        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(LOGIN_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("the.access.token"))
                .andExpect(jsonPath("$.refreshToken").value("the-refresh-token"))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresInSeconds").value(900))
                .andExpect(jsonPath("$.role").value("DOCTOR"));
    }

    @Test
    void login_withMissingFieldsReturns400WithAMessagePerField() throws Exception {
        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.email").exists())
                .andExpect(jsonPath("$.details.password").exists());

        verifyNoInteractions(authService);
    }

    @Test
    void login_withAPasswordOver72CharactersOrAnEmailOver255Returns400() throws Exception {
        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + "e".repeat(256) + "\",\"password\":\"" + "p".repeat(73) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.email").exists())
                .andExpect(jsonPath("$.details.password").exists());

        verifyNoInteractions(authService);
    }

    @Test
    void login_withMalformedJsonReturns400() throws Exception {
        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{oops"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));

        verifyNoInteractions(authService);
    }

    @Test
    void login_wrongCredentialsReturn401AndALockedAccountReturns429() throws Exception {
        when(authService.login("staff@example.test", "correct-horse-battery"))
                .thenThrow(new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Email or password is incorrect"))
                .thenThrow(new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", "Too many failed sign-in attempts. Try again later"));

        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(LOGIN_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(LOGIN_BODY))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_ATTEMPTS"));
    }

    // ---- refresh and logout ----

    @Test
    void refresh_returns200WithNewTokens() throws Exception {
        when(sessionService.refresh("old-refresh-token")).thenReturn(TOKENS);

        mockMvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"old-refresh-token\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refreshToken").value("the-refresh-token"));
    }

    @Test
    void refresh_anInvalidOrReusedTokenReturns401() throws Exception {
        when(sessionService.refresh("bad")).thenThrow(
                new ApiException(HttpStatus.UNAUTHORIZED, "REFRESH_TOKEN_REUSED", "This refresh token was already used or revoked. Sign in again"));

        mockMvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON).content("{\"refreshToken\":\"bad\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("REFRESH_TOKEN_REUSED"));
    }

    @Test
    void refreshAndLogout_withoutATokenReturn400() throws Exception {
        mockMvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.refreshToken").exists());
        mockMvc.perform(post("/api/auth/logout").contentType(MediaType.APPLICATION_JSON).content("{\"refreshToken\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.refreshToken").exists());

        verifyNoInteractions(sessionService);
    }

    @Test
    void logout_returns204WithNoBody() throws Exception {
        mockMvc.perform(post("/api/auth/logout").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"some-refresh-token\"}"))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(sessionService).logout("some-refresh-token");
    }

    // ---- phone codes ----

    @Test
    void requestOtp_returns202() throws Exception {
        when(otpService.request("9876543210")).thenReturn(new OtpRequestedResponse("123456"));

        mockMvc.perform(post("/api/auth/otp/request").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"9876543210\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.devCode").value("123456"));
    }

    @Test
    void requestOtp_withoutANumberReturns400() throws Exception {
        mockMvc.perform(post("/api/auth/otp/request").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.phoneNumber").exists());

        verifyNoInteractions(otpService);
    }

    @Test
    void requestOtp_theServicesRefusalsKeepTheirStatusAndCode() throws Exception {
        when(otpService.request("9876543210"))
                .thenThrow(ApiException.badRequest("INVALID_PHONE_NUMBER", "Enter a valid 10-digit Indian mobile number"))
                .thenThrow(new ApiException(HttpStatus.TOO_MANY_REQUESTS, "OTP_REQUEST_LIMIT", "Too many codes were requested. Try again later"))
                .thenThrow(new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SMS_NOT_CONFIGURED", "Sign-in codes cannot be sent right now"));
        String body = "{\"phoneNumber\":\"9876543210\"}";

        mockMvc.perform(post("/api/auth/otp/request").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/auth/otp/request").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("OTP_REQUEST_LIMIT"));
        mockMvc.perform(post("/api/auth/otp/request").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("SMS_NOT_CONFIGURED"));
    }

    @Test
    void verifyOtp_returns200WithTokens() throws Exception {
        when(otpService.verify("9876543210", "123456")).thenReturn(new TokenResponse("a", "r", "Bearer", 900, Role.PATIENT));

        mockMvc.perform(post("/api/auth/otp/verify").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"9876543210\",\"code\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("PATIENT"));
    }

    @Test
    void verifyOtp_aCodeThatIsNotSixDigitsReturns400() throws Exception {
        for (String code : new String[] {"12345", "1234567", "abcdef", "12 456"}) {
            mockMvc.perform(post("/api/auth/otp/verify").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"phoneNumber\":\"9876543210\",\"code\":\"" + code + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.details.code").exists());
        }

        verifyNoInteractions(otpService);
    }

    @Test
    void verifyOtp_aWrongCodeReturns401() throws Exception {
        when(otpService.verify("9876543210", "123456"))
                .thenThrow(new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_OTP", "The code is incorrect or has expired"));

        mockMvc.perform(post("/api/auth/otp/verify").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"9876543210\",\"code\":\"123456\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_OTP"));
    }

    // ---- me ----

    @Test
    void me_returnsTheSignedInUser() throws Exception {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), Role.DOCTOR, UUID.randomUUID(), null, null, UUID.randomUUID());
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(user.toAuthentication());
        SecurityContextHolder.setContext(context);

        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(user.userId().toString()))
                .andExpect(jsonPath("$.role").value("DOCTOR"))
                .andExpect(jsonPath("$.hospitalId").value(user.hospitalId().toString()))
                .andExpect(jsonPath("$.doctorId").value(user.doctorId().toString()));
    }

    @Test
    void me_withNobodySignedInReturns401() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }
}
