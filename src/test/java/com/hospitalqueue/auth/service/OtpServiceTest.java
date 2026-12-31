package com.hospitalqueue.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import com.hospitalqueue.auth.dto.OtpRequestedResponse;
import com.hospitalqueue.auth.dto.TokenResponse;
import com.hospitalqueue.auth.entity.AppUser;
import com.hospitalqueue.auth.entity.OtpChallenge;
import com.hospitalqueue.auth.entity.Role;
import com.hospitalqueue.auth.repository.AppUserRepository;
import com.hospitalqueue.auth.repository.OtpChallengeRepository;
import com.hospitalqueue.common.exception.ApiException;
import com.hospitalqueue.patient.service.PatientService;

/**
 * Unit tests for {@link OtpService}: repositories and other services are faked; codes are generated and hashed for real. The
 * atomic counting and the races are proven against a real database in SessionIntegrationTest.
 */
@ExtendWith(MockitoExtension.class)
class OtpServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-29T05:00:00Z");
    private static final String PHONE = "+919876543210";
    private static final String CODE = "123456";

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);

    @Mock
    private PatientService patientService;

    @Mock
    private AppUserRepository userRepository;

    @Mock
    private OtpChallengeRepository challengeRepository;

    @Mock
    private SessionService sessionService;

    @Mock
    private ObjectProvider<OtpSender> senderProvider;

    private OtpService service(boolean stubEnabled) {
        return new OtpService(patientService, userRepository, challengeRepository, sessionService, encoder, senderProvider,
                clock, stubEnabled, 5, 5, 3, 10);
    }

    private static void assertApiError(Throwable thrown, HttpStatus status, String code) {
        assertThat(thrown).isInstanceOf(ApiException.class);
        ApiException exception = (ApiException) thrown;
        assertThat(exception.getStatus()).isEqualTo(status);
        assertThat(exception.getCode()).isEqualTo(code);
    }

    private OtpChallenge challenge(Instant expiresAt) {
        OtpChallenge challenge = new OtpChallenge(PHONE, encoder.encode(CODE), expiresAt);
        ReflectionTestUtils.setField(challenge, "id", UUID.randomUUID());
        return challenge;
    }

    private static AppUser patientAccount(UUID patientId) {
        AppUser account = new AppUser(Role.PATIENT, null, null, null, null, patientId, null);
        ReflectionTestUtils.setField(account, "id", UUID.randomUUID());
        return account;
    }

    private static TokenResponse tokens() {
        return new TokenResponse("access", "refresh", "Bearer", 900, Role.PATIENT);
    }

    // ---- request ----

    @Test
    void request_anInvalidNumberIsRefusedBeforeAnythingElseHappens() {
        assertThatThrownBy(() -> service(true).request("12345"))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.BAD_REQUEST, "INVALID_PHONE_NUMBER"));

        verifyNoInteractions(challengeRepository, patientService);
    }

    @Test
    void request_forARegisteredPatientTheStubReturnsTheCodeAndStoresOnlyItsHash() {
        when(challengeRepository.countByPhoneNumberAndCreatedAtAfter(anyString(), any(Instant.class))).thenReturn(0L);
        when(patientService.findIdByPhone(PHONE)).thenReturn(Optional.of(UUID.randomUUID()));

        OtpRequestedResponse response = service(true).request("98765 43210");

        assertThat(response.devCode()).matches("\\d{6}");
        ArgumentCaptor<OtpChallenge> saved = ArgumentCaptor.forClass(OtpChallenge.class);
        InOrder order = inOrder(challengeRepository);
        order.verify(challengeRepository).consumeOpenChallenges(PHONE);
        order.verify(challengeRepository).save(saved.capture());
        assertThat(saved.getValue().getPhoneNumber()).isEqualTo(PHONE);
        assertThat(saved.getValue().getCodeHash()).isNotEqualTo(response.devCode());
        assertThat(encoder.matches(response.devCode(), saved.getValue().getCodeHash())).isTrue();
        assertThat(saved.getValue().getExpiresAt()).isEqualTo(NOW.plusSeconds(300));
    }

    @Test
    void request_forANumberThatIsNotAPatientLooksTheSameAndStillStoresAChallenge() {
        when(challengeRepository.countByPhoneNumberAndCreatedAtAfter(anyString(), any(Instant.class))).thenReturn(0L);
        when(patientService.findIdByPhone(PHONE)).thenReturn(Optional.empty());

        OtpRequestedResponse response = service(true).request(PHONE);

        assertThat(response.devCode()).isNull();
        verify(challengeRepository).save(any(OtpChallenge.class));
    }

    @Test
    void request_tooManyRecentRequestsAreRefusedWithoutStoringAnything() {
        when(challengeRepository.countByPhoneNumberAndCreatedAtAfter(eq(PHONE), any(Instant.class))).thenReturn(3L);

        assertThatThrownBy(() -> service(true).request(PHONE))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.TOO_MANY_REQUESTS, "OTP_REQUEST_LIMIT"));

        verify(challengeRepository, never()).save(any(OtpChallenge.class));
    }

    @Test
    void request_theRequestLimitLooksBackExactlyTenMinutes() {
        when(challengeRepository.countByPhoneNumberAndCreatedAtAfter(anyString(), any(Instant.class))).thenReturn(0L);
        when(patientService.findIdByPhone(PHONE)).thenReturn(Optional.empty());

        service(true).request(PHONE);

        verify(challengeRepository).countByPhoneNumberAndCreatedAtAfter(PHONE, NOW.minusSeconds(600));
    }

    @Test
    void request_withARealSenderTheCodeIsSentAndNeverReturned() {
        AtomicReference<String> sentTo = new AtomicReference<>();
        AtomicReference<String> sentCode = new AtomicReference<>();
        OtpSender sender = (phone, code) -> {
            sentTo.set(phone);
            sentCode.set(code);
        };
        when(senderProvider.getIfAvailable()).thenReturn(sender);
        when(challengeRepository.countByPhoneNumberAndCreatedAtAfter(anyString(), any(Instant.class))).thenReturn(0L);
        when(patientService.findIdByPhone(PHONE)).thenReturn(Optional.of(UUID.randomUUID()));

        OtpRequestedResponse response = service(false).request(PHONE);

        assertThat(response.devCode()).isNull();
        assertThat(sentTo.get()).isEqualTo(PHONE);
        assertThat(sentCode.get()).matches("\\d{6}");
        ArgumentCaptor<OtpChallenge> saved = ArgumentCaptor.forClass(OtpChallenge.class);
        verify(challengeRepository).save(saved.capture());
        assertThat(encoder.matches(sentCode.get(), saved.getValue().getCodeHash())).isTrue();
    }

    @Test
    void request_withNoStubAndNoSenderFailsClosed() {
        when(senderProvider.getIfAvailable()).thenReturn(null);

        assertThatThrownBy(() -> service(false).request(PHONE))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.SERVICE_UNAVAILABLE, "SMS_NOT_CONFIGURED"));

        verifyNoInteractions(challengeRepository);
    }

    // ---- verify ----

    @Test
    void verify_theRightCodeSignsAnExistingPatientAccountIn() {
        UUID patientId = UUID.randomUUID();
        OtpChallenge challenge = challenge(NOW.plusSeconds(60));
        AppUser account = patientAccount(patientId);
        when(challengeRepository.findFirstByPhoneNumberAndConsumedAtIsNullOrderByCreatedAtDesc(PHONE)).thenReturn(Optional.of(challenge));
        when(challengeRepository.countAttempt(challenge.getId(), 5)).thenReturn(1);
        when(challengeRepository.consume(challenge.getId())).thenReturn(1);
        when(patientService.findIdByPhone(PHONE)).thenReturn(Optional.of(patientId));
        when(userRepository.findByPatientId(patientId)).thenReturn(Optional.of(account));
        when(sessionService.startSession(account)).thenReturn(tokens());

        TokenResponse response = service(true).verify("9876543210", CODE);

        assertThat(response.role()).isEqualTo(Role.PATIENT);
        verify(userRepository, never()).saveAndFlush(any(AppUser.class));
    }

    @Test
    void verify_aPatientSigningInForTheFirstTimeGetsAnAccount() {
        UUID patientId = UUID.randomUUID();
        OtpChallenge challenge = challenge(NOW.plusSeconds(60));
        when(challengeRepository.findFirstByPhoneNumberAndConsumedAtIsNullOrderByCreatedAtDesc(PHONE)).thenReturn(Optional.of(challenge));
        when(challengeRepository.countAttempt(challenge.getId(), 5)).thenReturn(1);
        when(challengeRepository.consume(challenge.getId())).thenReturn(1);
        when(patientService.findIdByPhone(PHONE)).thenReturn(Optional.of(patientId));
        when(userRepository.findByPatientId(patientId)).thenReturn(Optional.empty());
        when(userRepository.saveAndFlush(any(AppUser.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(sessionService.startSession(any(AppUser.class))).thenReturn(tokens());

        service(true).verify(PHONE, CODE);

        ArgumentCaptor<AppUser> created = ArgumentCaptor.forClass(AppUser.class);
        verify(userRepository).saveAndFlush(created.capture());
        assertThat(created.getValue().getRole()).isEqualTo(Role.PATIENT);
        assertThat(created.getValue().getPatientId()).isEqualTo(patientId);
        assertThat(created.getValue().getEmail()).isNull();
        assertThat(created.getValue().getPasswordHash()).isNull();
    }

    @Test
    void verify_ifASimultaneousSignInCreatedTheAccountFirstThatAccountIsUsed() {
        UUID patientId = UUID.randomUUID();
        OtpChallenge challenge = challenge(NOW.plusSeconds(60));
        AppUser winner = patientAccount(patientId);
        when(challengeRepository.findFirstByPhoneNumberAndConsumedAtIsNullOrderByCreatedAtDesc(PHONE)).thenReturn(Optional.of(challenge));
        when(challengeRepository.countAttempt(challenge.getId(), 5)).thenReturn(1);
        when(challengeRepository.consume(challenge.getId())).thenReturn(1);
        when(patientService.findIdByPhone(PHONE)).thenReturn(Optional.of(patientId));
        when(userRepository.findByPatientId(patientId)).thenReturn(Optional.empty(), Optional.of(winner));
        when(userRepository.saveAndFlush(any(AppUser.class))).thenThrow(new DataIntegrityViolationException("duplicate patient_id"));
        when(sessionService.startSession(winner)).thenReturn(tokens());

        assertThat(service(true).verify(PHONE, CODE).role()).isEqualTo(Role.PATIENT);
    }

    @Test
    void verify_aWrongCodeIsRefusedAndCountedButNeverUsesTheChallenge() {
        OtpChallenge challenge = challenge(NOW.plusSeconds(60));
        when(challengeRepository.findFirstByPhoneNumberAndConsumedAtIsNullOrderByCreatedAtDesc(PHONE)).thenReturn(Optional.of(challenge));
        when(challengeRepository.countAttempt(challenge.getId(), 5)).thenReturn(1);

        assertThatThrownBy(() -> service(true).verify(PHONE, "654321"))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.UNAUTHORIZED, "INVALID_OTP"));

        verify(challengeRepository, never()).consume(any(UUID.class));
        verifyNoInteractions(sessionService);
    }

    @Test
    void verify_noCodeAtAllIsRefused() {
        when(challengeRepository.findFirstByPhoneNumberAndConsumedAtIsNullOrderByCreatedAtDesc(PHONE)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service(true).verify(PHONE, CODE))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.UNAUTHORIZED, "INVALID_OTP"));
    }

    @Test
    void verify_anExpiredCodeIsRefusedWithoutCountingAGuess() {
        OtpChallenge expired = challenge(NOW);
        when(challengeRepository.findFirstByPhoneNumberAndConsumedAtIsNullOrderByCreatedAtDesc(PHONE)).thenReturn(Optional.of(expired));

        assertThatThrownBy(() -> service(true).verify(PHONE, CODE))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.UNAUTHORIZED, "INVALID_OTP"));

        verify(challengeRepository, never()).countAttempt(any(UUID.class), anyInt());
    }

    @Test
    void verify_aCodeWhoseGuessesAreUsedUpIsRefusedEvenWhenTheCodeIsRight() {
        OtpChallenge challenge = challenge(NOW.plusSeconds(60));
        when(challengeRepository.findFirstByPhoneNumberAndConsumedAtIsNullOrderByCreatedAtDesc(PHONE)).thenReturn(Optional.of(challenge));
        when(challengeRepository.countAttempt(challenge.getId(), 5)).thenReturn(0);

        assertThatThrownBy(() -> service(true).verify(PHONE, CODE))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.UNAUTHORIZED, "INVALID_OTP"));

        verify(challengeRepository, never()).consume(any(UUID.class));
    }

    @Test
    void verify_ifTheCodeWasUsedBySimultaneousRequestFirstThisOneIsRefused() {
        OtpChallenge challenge = challenge(NOW.plusSeconds(60));
        when(challengeRepository.findFirstByPhoneNumberAndConsumedAtIsNullOrderByCreatedAtDesc(PHONE)).thenReturn(Optional.of(challenge));
        when(challengeRepository.countAttempt(challenge.getId(), 5)).thenReturn(1);
        when(challengeRepository.consume(challenge.getId())).thenReturn(0);

        assertThatThrownBy(() -> service(true).verify(PHONE, CODE))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.UNAUTHORIZED, "INVALID_OTP"));

        verifyNoInteractions(sessionService);
    }

    @Test
    void verify_aCodeForANumberThatIsNoLongerAPatientIsRefused() {
        OtpChallenge challenge = challenge(NOW.plusSeconds(60));
        when(challengeRepository.findFirstByPhoneNumberAndConsumedAtIsNullOrderByCreatedAtDesc(PHONE)).thenReturn(Optional.of(challenge));
        when(challengeRepository.countAttempt(challenge.getId(), 5)).thenReturn(1);
        when(challengeRepository.consume(challenge.getId())).thenReturn(1);
        when(patientService.findIdByPhone(PHONE)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service(true).verify(PHONE, CODE))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.UNAUTHORIZED, "INVALID_OTP"));

        verifyNoInteractions(sessionService);
    }

    @Test
    void verify_anInvalidNumberIsRefusedAsBadRequest() {
        assertThatThrownBy(() -> service(true).verify("123", CODE))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.BAD_REQUEST, "INVALID_PHONE_NUMBER"));
    }
}
