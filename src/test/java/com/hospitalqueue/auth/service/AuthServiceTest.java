package com.hospitalqueue.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import com.hospitalqueue.auth.dto.TokenResponse;
import com.hospitalqueue.auth.entity.AppUser;
import com.hospitalqueue.auth.entity.Role;
import com.hospitalqueue.auth.repository.AppUserRepository;
import com.hospitalqueue.common.exception.ApiException;

/**
 * Unit tests for {@link AuthService}: the repository and the session service are faked; passwords are hashed for real (with
 * the cheapest BCrypt setting). The atomic counting and the real lock are proven against a real database in AuthIntegrationTest.
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-29T05:00:00Z");
    private static final String PASSWORD = "correct-horse-battery";

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final TokenResponse tokens = new TokenResponse("access", "refresh", "Bearer", 900, Role.DOCTOR);

    @Mock
    private AppUserRepository userRepository;

    @Mock
    private SessionService sessionService;

    private AuthService service;

    @BeforeEach
    void setUp() {
        service = new AuthService(userRepository, sessionService, encoder, clock, 5, 15);
    }

    private AppUser staffUser(Role role, Instant lockedUntil) {
        AppUser user = new AppUser(role, "Staff@Example.Test", encoder.encode(PASSWORD), null, null, null, null);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(user, "lockedUntil", lockedUntil);
        return user;
    }

    private static void assertApiError(Throwable thrown, HttpStatus status, String code) {
        assertThat(thrown).isInstanceOf(ApiException.class);
        ApiException exception = (ApiException) thrown;
        assertThat(exception.getStatus()).isEqualTo(status);
        assertThat(exception.getCode()).isEqualTo(code);
    }

    @Test
    void login_withTheRightPasswordStartsASessionAndClearsTheFailureCount() {
        AppUser user = staffUser(Role.SYSTEM_ADMIN, null);
        when(userRepository.findByEmail("staff@example.test")).thenReturn(Optional.of(user));
        when(sessionService.startSession(user)).thenReturn(tokens);

        assertThat(service.login("staff@example.test", PASSWORD)).isSameAs(tokens);

        verify(userRepository).recordSuccessfulLogin(user.getId());
        verify(userRepository, never()).recordFailedLogin(any(UUID.class), anyInt(), anyInt());
    }

    @Test
    void login_findsTheAccountWhateverTheLetterCaseOrSpacesOfTheEmail() {
        AppUser user = staffUser(Role.SYSTEM_ADMIN, null);
        when(userRepository.findByEmail("staff@example.test")).thenReturn(Optional.of(user));
        when(sessionService.startSession(user)).thenReturn(tokens);

        assertThat(service.login("  STAFF@Example.TEST ", PASSWORD)).isSameAs(tokens);
    }

    @Test
    void login_anUnknownEmailGivesTheSameAnswerAsAWrongPasswordAndCountsNothing() {
        when(userRepository.findByEmail("nobody@example.test")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.login("nobody@example.test", PASSWORD))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS"))
                .hasMessage("Email or password is incorrect");

        verify(userRepository, never()).recordFailedLogin(any(UUID.class), anyInt(), anyInt());
        verifyNoInteractions(sessionService);
    }

    @Test
    void login_aWrongPasswordIsRefusedAndCountedAgainstTheAccount() {
        AppUser user = staffUser(Role.SYSTEM_ADMIN, null);
        when(userRepository.findByEmail("staff@example.test")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.login("staff@example.test", "wrong-password"))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS"))
                .hasMessage("Email or password is incorrect");

        verify(userRepository).recordFailedLogin(user.getId(), 5, 900);
        verify(userRepository, never()).recordSuccessfulLogin(any(UUID.class));
        verifyNoInteractions(sessionService);
    }

    @Test
    void login_aPasswordLongerThanBcryptCanCheckIsRefusedAndCounted() {
        AppUser user = staffUser(Role.SYSTEM_ADMIN, null);
        when(userRepository.findByEmail("staff@example.test")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.login("staff@example.test", "x".repeat(73)))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS"));

        verify(userRepository).recordFailedLogin(user.getId(), 5, 900);
    }

    @Test
    void login_aPatientAccountHasNoPasswordAndCanNeverSignInHere() {
        AppUser patient = new AppUser(Role.PATIENT, null, null, null, null, UUID.randomUUID(), null);
        ReflectionTestUtils.setField(patient, "id", UUID.randomUUID());
        when(userRepository.findByEmail("patient@example.test")).thenReturn(Optional.of(patient));

        assertThatThrownBy(() -> service.login("patient@example.test", PASSWORD))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS"));

        verify(userRepository, never()).recordFailedLogin(any(UUID.class), anyInt(), anyInt());
        verifyNoInteractions(sessionService);
    }

    @Test
    void login_aLockedAccountIsRefusedEvenWithTheRightPassword() {
        AppUser user = staffUser(Role.SYSTEM_ADMIN, NOW.plusSeconds(60));
        when(userRepository.findByEmail("staff@example.test")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.login("staff@example.test", PASSWORD))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS"));

        verify(userRepository, never()).recordFailedLogin(any(UUID.class), anyInt(), anyInt());
        verify(userRepository, never()).recordSuccessfulLogin(any(UUID.class));
        verifyNoInteractions(sessionService);
    }

    @Test
    void login_onceTheLockHasExpiredTheAccountCanSignInAgain() {
        AppUser user = staffUser(Role.SYSTEM_ADMIN, NOW.minusSeconds(1));
        when(userRepository.findByEmail("staff@example.test")).thenReturn(Optional.of(user));
        when(sessionService.startSession(user)).thenReturn(tokens);

        assertThat(service.login("staff@example.test", PASSWORD)).isSameAs(tokens);

        verify(userRepository).recordSuccessfulLogin(user.getId());
    }
}
