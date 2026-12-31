package com.hospitalqueue.auth.service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.hospitalqueue.auth.dto.OtpRequestedResponse;
import com.hospitalqueue.auth.dto.TokenResponse;
import com.hospitalqueue.auth.entity.AppUser;
import com.hospitalqueue.auth.entity.OtpChallenge;
import com.hospitalqueue.auth.entity.Role;
import com.hospitalqueue.auth.repository.AppUserRepository;
import com.hospitalqueue.auth.repository.OtpChallengeRepository;
import com.hospitalqueue.common.exception.ApiException;
import com.hospitalqueue.common.util.PhoneNumbers;
import com.hospitalqueue.patient.service.PatientService;

/**
 * Patient sign-in with a six-digit code sent to the phone.
 *
 * <p><b>Requesting</b> a code behaves identically for every valid number, registered or not (same 202 answer, same request
 * limit, same work), so it cannot be used to find out who is a patient. The code is delivered only to registered patients. At
 * most a few codes can be requested per number in a time window, a newer code retires the older ones, and a code is stored
 * only as a BCrypt hash.
 *
 * <p><b>Verifying</b> counts every guess atomically (a few guesses per code), requires the code to be unexpired, and uses
 * it exactly once even when two requests race. A wrong, expired, used-up or unknown code all give the same answer (401
 * {@code INVALID_OTP}). On success the patient's login account is created on first use and a session starts.
 *
 * <p>Codes are never logged, except by the development stub ({@code app.auth.otp-stub-enabled=true}), which also returns the
 * code in the response so the flow can be tried without an SMS provider. Without the stub and without an {@link OtpSender}
 * bean the request fails closed with 503 {@code SMS_NOT_CONFIGURED}.
 */
@Service
public class OtpService {

    private static final Logger log = LoggerFactory.getLogger(OtpService.class);

    private final PatientService patientService;
    private final AppUserRepository userRepository;
    private final OtpChallengeRepository challengeRepository;
    private final SessionService sessionService;
    private final PasswordEncoder passwordEncoder;
    private final ObjectProvider<OtpSender> senderProvider;
    private final Clock clock;
    private final boolean stubEnabled;
    private final Duration validity;
    private final int maxAttempts;
    private final int maxRequests;
    private final Duration requestWindow;
    private final SecureRandom random = new SecureRandom();

    public OtpService(PatientService patientService,
                      AppUserRepository userRepository,
                      OtpChallengeRepository challengeRepository,
                      SessionService sessionService,
                      PasswordEncoder passwordEncoder,
                      ObjectProvider<OtpSender> senderProvider,
                      Clock clock,
                      @Value("${app.auth.otp-stub-enabled:false}") boolean stubEnabled,
                      @Value("${app.auth.otp-minutes:5}") long otpMinutes,
                      @Value("${app.auth.otp-max-attempts:5}") int maxAttempts,
                      @Value("${app.auth.otp-max-requests:3}") int maxRequests,
                      @Value("${app.auth.otp-request-window-minutes:10}") long windowMinutes) {
        this.patientService = patientService;
        this.userRepository = userRepository;
        this.challengeRepository = challengeRepository;
        this.sessionService = sessionService;
        this.passwordEncoder = passwordEncoder;
        this.senderProvider = senderProvider;
        this.clock = clock;
        this.stubEnabled = stubEnabled;
        this.validity = Duration.ofMinutes(otpMinutes);
        this.maxAttempts = maxAttempts;
        this.maxRequests = maxRequests;
        this.requestWindow = Duration.ofMinutes(windowMinutes);
    }

    /**
     * Creates a code for the phone number and delivers it to the patient.
     *
     * @param rawPhoneNumber the number as typed, with or without +91
     * @return always the same shape; {@code devCode} is filled only by the development stub, for a registered patient
     * @throws ApiException 400 {@code INVALID_PHONE_NUMBER}; 429 {@code OTP_REQUEST_LIMIT} when too many codes were requested
     *                      recently; 503 {@code SMS_NOT_CONFIGURED} when no way to send codes is set up
     */
    public OtpRequestedResponse request(String rawPhoneNumber) {
        String phone = normalize(rawPhoneNumber);
        OtpSender sender = stubEnabled ? null : senderProvider.getIfAvailable();
        if (!stubEnabled && sender == null) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SMS_NOT_CONFIGURED", "Sign-in codes cannot be sent right now");
        }
        Instant now = Instant.now(clock);
        if (challengeRepository.countByPhoneNumberAndCreatedAtAfter(phone, now.minus(requestWindow)) >= maxRequests) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "OTP_REQUEST_LIMIT",
                    "Too many codes were requested. Try again later");
        }

        String code = String.format("%06d", random.nextInt(1_000_000));
        challengeRepository.consumeOpenChallenges(phone);
        challengeRepository.save(new OtpChallenge(phone, passwordEncoder.encode(code), now.plus(validity)));

        if (patientService.findIdByPhone(phone).isEmpty()) {
            return new OtpRequestedResponse(null);
        }
        if (stubEnabled) {
            log.info("DEVELOPMENT OTP stub: the sign-in code for {} is {}", PhoneNumbers.mask(phone), code);
            return new OtpRequestedResponse(code);
        }
        sender.send(phone, code);
        return new OtpRequestedResponse(null);
    }

    /**
     * Signs a patient in with the code.
     *
     * @param rawPhoneNumber the number the code was requested for
     * @param code           the six-digit code
     * @return the patient's tokens
     * @throws ApiException 400 {@code INVALID_PHONE_NUMBER}; 401 {@code INVALID_OTP} for a wrong, expired, used or unknown code
     */
    public TokenResponse verify(String rawPhoneNumber, String code) {
        String phone = normalize(rawPhoneNumber);
        OtpChallenge challenge = challengeRepository.findFirstByPhoneNumberAndConsumedAtIsNullOrderByCreatedAtDesc(phone)
                .orElseThrow(OtpService::invalidOtp);
        if (!challenge.getExpiresAt().isAfter(Instant.now(clock))) {
            throw invalidOtp();
        }
        if (challengeRepository.countAttempt(challenge.getId(), maxAttempts) != 1) {
            throw invalidOtp();
        }
        if (!passwordEncoder.matches(code, challenge.getCodeHash())) {
            throw invalidOtp();
        }
        if (challengeRepository.consume(challenge.getId()) != 1) {
            throw invalidOtp();
        }

        UUID patientId = patientService.findIdByPhone(phone).orElseThrow(OtpService::invalidOtp);
        AppUser account = userRepository.findByPatientId(patientId).orElseGet(() -> createPatientAccount(patientId));
        return sessionService.startSession(account);
    }

    /** Creates the patient's login account on first sign-in; if a simultaneous sign-in created it first, uses that one. */
    private AppUser createPatientAccount(UUID patientId) {
        try {
            return userRepository.saveAndFlush(new AppUser(Role.PATIENT, null, null, null, null, patientId, null));
        } catch (DataIntegrityViolationException alreadyCreated) {
            return userRepository.findByPatientId(patientId).orElseThrow(() -> alreadyCreated);
        }
    }

    private static String normalize(String rawPhoneNumber) {
        return PhoneNumbers.normalize(rawPhoneNumber).orElseThrow(() -> ApiException.badRequest("INVALID_PHONE_NUMBER",
                "Enter a valid 10-digit Indian mobile number"));
    }

    private static ApiException invalidOtp() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_OTP", "The code is incorrect or has expired");
    }
}
