package com.hospitalqueue.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.hospitalqueue.auth.entity.Role;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;

/** Unit tests for {@link JwtService}: what it accepts and, above all, everything it must refuse. No Spring needed. */
class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-" + "0123456789".repeat(6);
    private static final Instant NOW = Instant.parse("2026-12-29T05:00:00Z");

    private static JwtService serviceAt(Instant instant) {
        return serviceWith(SECRET, "hospital-queue", instant);
    }

    private static JwtService serviceWith(String secret, String issuer, Instant instant) {
        return new JwtService(secret, issuer, 15, Clock.fixed(instant, ZoneOffset.UTC));
    }

    private static AuthenticatedUser doctor() {
        return new AuthenticatedUser(UUID.randomUUID(), Role.DOCTOR, UUID.randomUUID(), null, null, UUID.randomUUID());
    }

    private static JWTClaimsSet.Builder claims(Instant expiresAt) {
        return new JWTClaimsSet.Builder()
                .subject(UUID.randomUUID().toString())
                .issuer("hospital-queue")
                .expirationTime(Date.from(expiresAt))
                .claim("role", "SYSTEM_ADMIN");
    }

    @Test
    void aTokenCarriesEveryLinkOfADoctorAndComesBackUnchanged() {
        JwtService service = serviceAt(NOW);
        AuthenticatedUser user = doctor();

        assertThat(service.verify(service.issueAccessToken(user))).isEqualTo(user);
    }

    @Test
    void aPatientTokenCarriesOnlyThePatientLink() {
        JwtService service = serviceAt(NOW);
        AuthenticatedUser patient = new AuthenticatedUser(UUID.randomUUID(), Role.PATIENT, null, null, UUID.randomUUID(), null);

        AuthenticatedUser read = service.verify(service.issueAccessToken(patient));

        assertThat(read).isEqualTo(patient);
        assertThat(read.hospitalId()).isNull();
        assertThat(read.doctorId()).isNull();
    }

    @Test
    void everyRoleSurvivesARoundTrip() {
        JwtService service = serviceAt(NOW);
        for (Role role : Role.values()) {
            AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), role, null, null, null, null);
            assertThat(service.verify(service.issueAccessToken(user)).role()).isEqualTo(role);
        }
    }

    @Test
    void theLifetimeIsFifteenMinutesAndAnExpiredTokenIsRefused() {
        String token = serviceAt(NOW).issueAccessToken(doctor());

        assertThat(serviceAt(NOW).accessTokenSeconds()).isEqualTo(900);
        assertThat(serviceAt(NOW.plusSeconds(899)).verify(token)).isNotNull();
        assertThatThrownBy(() -> serviceAt(NOW.plusSeconds(900)).verify(token))
                .isInstanceOf(JwtService.InvalidTokenException.class);
        assertThatThrownBy(() -> serviceAt(NOW.plusSeconds(3600)).verify(token))
                .isInstanceOf(JwtService.InvalidTokenException.class);
    }

    @Test
    void aTokenWhosePayloadWasEditedIsRefused() {
        JwtService service = serviceAt(NOW);
        String token = service.issueAccessToken(doctor());
        String[] parts = token.split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
                .replace("\"role\":\"DOCTOR\"", "\"role\":\"SYSTEM_ADMIN\"");
        String forged = parts[0] + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8))
                + "." + parts[2];

        assertThat(payload).contains("SYSTEM_ADMIN");
        assertThatThrownBy(() -> service.verify(forged)).isInstanceOf(JwtService.InvalidTokenException.class);
    }

    @Test
    void aTokenSignedWithAnotherSecretIsRefused() {
        String foreign = serviceWith("another-secret-" + "9876543210".repeat(4), "hospital-queue", NOW).issueAccessToken(doctor());

        assertThatThrownBy(() -> serviceAt(NOW).verify(foreign)).isInstanceOf(JwtService.InvalidTokenException.class);
    }

    @Test
    void aTokenFromAnotherIssuerIsRefused() {
        String foreign = serviceWith(SECRET, "someone-else", NOW).issueAccessToken(doctor());

        assertThatThrownBy(() -> serviceAt(NOW).verify(foreign)).isInstanceOf(JwtService.InvalidTokenException.class);
    }

    @Test
    void anUnsignedTokenWithAlgorithmNoneIsRefused() {
        String unsigned = new PlainJWT(claims(NOW.plusSeconds(600)).build()).serialize();

        assertThatThrownBy(() -> serviceAt(NOW).verify(unsigned)).isInstanceOf(JwtService.InvalidTokenException.class);
    }

    @Test
    void aTokenUsingAnotherSigningAlgorithmIsRefusedEvenWithTheRightSecret() throws Exception {
        SignedJWT other = new SignedJWT(new JWSHeader(JWSAlgorithm.HS512), claims(NOW.plusSeconds(600)).build());
        other.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> serviceAt(NOW).verify(other.serialize())).isInstanceOf(JwtService.InvalidTokenException.class);
    }

    @Test
    void aSignedTokenWithoutAnExpiryIsRefused() throws Exception {
        SignedJWT noExpiry = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder()
                .subject(UUID.randomUUID().toString()).issuer("hospital-queue").claim("role", "SYSTEM_ADMIN").build());
        noExpiry.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> serviceAt(NOW).verify(noExpiry.serialize())).isInstanceOf(JwtService.InvalidTokenException.class);
    }

    @Test
    void aSignedTokenWithAnUnknownRoleOrABrokenIdIsRefused() throws Exception {
        for (JWTClaimsSet bad : new JWTClaimsSet[] {
                claims(NOW.plusSeconds(600)).claim("role", "GOD").build(),
                claims(NOW.plusSeconds(600)).subject("not-a-uuid").build(),
                claims(NOW.plusSeconds(600)).claim("hospitalId", "not-a-uuid").build()}) {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), bad);
            jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));

            assertThatThrownBy(() -> serviceAt(NOW).verify(jwt.serialize())).isInstanceOf(JwtService.InvalidTokenException.class);
        }
    }

    @Test
    void garbageIsRefused() {
        JwtService service = serviceAt(NOW);
        for (String garbage : new String[] {"", " ", "abc", "a.b.c", "....", "Bearer abc", null}) {
            assertThatThrownBy(() -> service.verify(garbage)).isInstanceOf(JwtService.InvalidTokenException.class);
        }
    }

    @Test
    void aSecretShorterThan32CharactersIsRefusedAtStartUp() {
        assertThatThrownBy(() -> serviceWith("too-short-secret", "hospital-queue", NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theDevelopmentSecretStillWorksButIsTheOneToReplace() {
        JwtService service = serviceWith(JwtService.DEV_SECRET, "hospital-queue", NOW);

        assertThat(service.verify(service.issueAccessToken(doctor()))).isNotNull();
    }
}
