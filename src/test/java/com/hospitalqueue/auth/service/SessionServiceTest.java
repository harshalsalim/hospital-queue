package com.hospitalqueue.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import com.hospitalqueue.auth.dto.TokenResponse;
import com.hospitalqueue.auth.entity.AppUser;
import com.hospitalqueue.auth.entity.RefreshToken;
import com.hospitalqueue.auth.entity.Role;
import com.hospitalqueue.auth.repository.AppUserRepository;
import com.hospitalqueue.auth.repository.RefreshTokenRepository;
import com.hospitalqueue.auth.security.AuthenticatedUser;
import com.hospitalqueue.auth.security.JwtService;
import com.hospitalqueue.common.exception.ApiException;

/**
 * Unit tests for {@link SessionService}: repositories are faked; tokens are generated, hashed and signed for real. The atomic
 * revocation and the races are proven against a real database in SessionIntegrationTest.
 */
@ExtendWith(MockitoExtension.class)
class SessionServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-29T05:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final JwtService jwtService = new JwtService("session-test-secret-" + "0123456789".repeat(4), "hospital-queue", 15, clock);

    @Mock
    private RefreshTokenRepository tokenRepository;

    @Mock
    private AppUserRepository userRepository;

    @Mock
    private PlatformTransactionManager transactionManager;

    private SessionService service;
    private AppUser user;

    @BeforeEach
    void setUp() {
        lenient().when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        service = new SessionService(jwtService, tokenRepository, userRepository, new TransactionTemplate(transactionManager), clock, 14);
        user = new AppUser(Role.HOSPITAL_ADMIN, "admin@example.test", "hash", UUID.randomUUID(), null, null, null);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
    }

    private RefreshToken storedToken(String rawToken, Instant expiresAt, boolean revoked) {
        RefreshToken token = new RefreshToken(user.getId(), UUID.randomUUID(), SessionService.hash(rawToken), expiresAt);
        ReflectionTestUtils.setField(token, "id", UUID.randomUUID());
        if (revoked) {
            ReflectionTestUtils.setField(token, "revokedAt", NOW.minusSeconds(30));
        }
        return token;
    }

    private static void assertApiError(Throwable thrown, HttpStatus status, String code) {
        assertThat(thrown).isInstanceOf(ApiException.class);
        ApiException exception = (ApiException) thrown;
        assertThat(exception.getStatus()).isEqualTo(status);
        assertThat(exception.getCode()).isEqualTo(code);
    }

    @Test
    void startSession_returnsBothTokensAndStoresOnlyTheHashOfTheRefreshToken() {
        TokenResponse response = service.startSession(user);

        ArgumentCaptor<RefreshToken> saved = ArgumentCaptor.forClass(RefreshToken.class);
        verify(tokenRepository).save(saved.capture());
        assertThat(saved.getValue().getTokenHash()).isEqualTo(SessionService.hash(response.refreshToken()));
        assertThat(saved.getValue().getTokenHash()).isNotEqualTo(response.refreshToken()).hasSize(64);
        assertThat(saved.getValue().getUserId()).isEqualTo(user.getId());
        assertThat(saved.getValue().getExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(14)));
        assertThat(response.refreshToken()).hasSize(43);
        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.expiresInSeconds()).isEqualTo(900);
        assertThat(jwtService.verify(response.accessToken()))
                .isEqualTo(new AuthenticatedUser(user.getId(), Role.HOSPITAL_ADMIN, user.getHospitalId(), null, null, null));
    }

    @Test
    void startSession_everySessionGetsItsOwnTokenAndFamily() {
        TokenResponse first = service.startSession(user);
        TokenResponse second = service.startSession(user);

        ArgumentCaptor<RefreshToken> saved = ArgumentCaptor.forClass(RefreshToken.class);
        verify(tokenRepository, org.mockito.Mockito.times(2)).save(saved.capture());
        assertThat(first.refreshToken()).isNotEqualTo(second.refreshToken());
        assertThat(saved.getAllValues().get(0).getFamilyId()).isNotEqualTo(saved.getAllValues().get(1).getFamilyId());
    }

    @Test
    void hash_isDeterministicSixtyFourLowerCaseHexCharacters() {
        assertThat(SessionService.hash("abc")).isEqualTo(SessionService.hash("abc")).isNotEqualTo(SessionService.hash("abd"))
                .matches("[0-9a-f]{64}");
    }

    @Test
    void refresh_exchangesAValidTokenForNewOnesInTheSameFamilyAndRevokesTheOldOne() {
        RefreshToken old = storedToken("the-old-token", NOW.plusSeconds(3600), false);
        when(tokenRepository.findByTokenHash(SessionService.hash("the-old-token"))).thenReturn(Optional.of(old));
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
        when(tokenRepository.revoke(old.getId())).thenReturn(1);

        TokenResponse renewed = service.refresh("the-old-token");

        ArgumentCaptor<RefreshToken> saved = ArgumentCaptor.forClass(RefreshToken.class);
        verify(tokenRepository).save(saved.capture());
        assertThat(saved.getValue().getFamilyId()).isEqualTo(old.getFamilyId());
        assertThat(renewed.refreshToken()).isNotEqualTo("the-old-token");
        assertThat(saved.getValue().getTokenHash()).isEqualTo(SessionService.hash(renewed.refreshToken()));
        assertThat(jwtService.verify(renewed.accessToken()).userId()).isEqualTo(user.getId());
        verify(tokenRepository, never()).revokeFamily(any(UUID.class));
        verify(transactionManager).commit(any());
    }

    @Test
    void refresh_anUnknownTokenIsRefused() {
        when(tokenRepository.findByTokenHash(SessionService.hash("nope"))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.refresh("nope"))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN"));
    }

    @Test
    void refresh_aTokenThatWasAlreadyUsedRevokesTheWholeFamilyAndIsRefused() {
        RefreshToken used = storedToken("used-token", NOW.plusSeconds(3600), true);
        when(tokenRepository.findByTokenHash(SessionService.hash("used-token"))).thenReturn(Optional.of(used));

        assertThatThrownBy(() -> service.refresh("used-token"))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.UNAUTHORIZED, "REFRESH_TOKEN_REUSED"));

        verify(tokenRepository).revokeFamily(used.getFamilyId());
        verify(tokenRepository, never()).revoke(any(UUID.class));
        verify(tokenRepository, never()).save(any(RefreshToken.class));
    }

    @Test
    void refresh_anExpiredTokenIsRefusedWithoutTouchingAnything() {
        RefreshToken expired = storedToken("expired-token", NOW, false);
        when(tokenRepository.findByTokenHash(SessionService.hash("expired-token"))).thenReturn(Optional.of(expired));

        assertThatThrownBy(() -> service.refresh("expired-token"))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN"));

        verify(tokenRepository, never()).revoke(any(UUID.class));
        verify(tokenRepository, never()).revokeFamily(any(UUID.class));
    }

    @Test
    void refresh_aTokenWhoseAccountIsGoneIsRefused() {
        RefreshToken orphan = storedToken("orphan-token", NOW.plusSeconds(3600), false);
        when(tokenRepository.findByTokenHash(SessionService.hash("orphan-token"))).thenReturn(Optional.of(orphan));
        when(userRepository.findById(user.getId())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.refresh("orphan-token"))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN"));

        verify(tokenRepository, never()).revoke(any(UUID.class));
    }

    @Test
    void refresh_ifAnotherRequestUsedTheTokenFirstTheFamilyIsRevokedAndNothingIsIssued() {
        RefreshToken contested = storedToken("contested-token", NOW.plusSeconds(3600), false);
        when(tokenRepository.findByTokenHash(SessionService.hash("contested-token"))).thenReturn(Optional.of(contested));
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
        when(tokenRepository.revoke(contested.getId())).thenReturn(0);

        assertThatThrownBy(() -> service.refresh("contested-token"))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.UNAUTHORIZED, "REFRESH_TOKEN_REUSED"));

        verify(tokenRepository).revokeFamily(contested.getFamilyId());
        verify(tokenRepository, never()).save(any(RefreshToken.class));
    }

    @Test
    void logout_revokesTheWholeFamilyAndIgnoresUnknownTokens() {
        RefreshToken known = storedToken("known-token", NOW.plusSeconds(3600), false);
        when(tokenRepository.findByTokenHash(SessionService.hash("known-token"))).thenReturn(Optional.of(known));
        when(tokenRepository.findByTokenHash(SessionService.hash("unknown-token"))).thenReturn(Optional.empty());

        service.logout("known-token");
        service.logout("unknown-token");

        verify(tokenRepository).revokeFamily(known.getFamilyId());
        verify(tokenRepository, org.mockito.Mockito.times(1)).revokeFamily(any(UUID.class));
    }
}
