package com.hospitalqueue.auth.security;

import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.hospitalqueue.auth.entity.Role;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

/**
 * Creates and checks access tokens: short-lived signed JWTs (HMAC-SHA256) that carry who the user is and their role.
 *
 * <p>A token is accepted only if it is a signed JWT with algorithm HS256 (never "none" and never another algorithm), the
 * signature matches the server's secret, the issuer is ours and it has not expired. Tokens carry ids and the role only, no
 * names, phone numbers or health data. The secret comes from {@code app.security.jwt-secret} (environment variable
 * JWT_SECRET) and must be at least 32 characters; the development default in application.yaml is public and must never be used
 * in a real deployment.
 */
@Component
public class JwtService {

    /** The public development secret from application.yaml; seeing it in use triggers a warning. */
    static final String DEV_SECRET = "dev-only-jwt-secret-change-me-0123456789abcdef";

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);
    private static final int MIN_SECRET_BYTES = 32;

    /** Thrown when a token is missing parts, forged, expired or otherwise not acceptable. Carries no details on purpose. */
    public static class InvalidTokenException extends RuntimeException {

        public InvalidTokenException() {
            super("Invalid access token");
        }
    }

    private final byte[] secret;
    private final String issuer;
    private final long accessTokenSeconds;
    private final Clock clock;

    /**
     * @param secret              the signing secret, at least 32 bytes
     * @param issuer              the issuer name written into and required in every token
     * @param accessTokenMinutes  how long an access token is valid
     * @param clock               the clock used for issue and expiry times
     * @throws IllegalStateException when the secret is shorter than 32 bytes
     */
    public JwtService(@Value("${app.security.jwt-secret}") String secret,
                      @Value("${app.security.jwt-issuer:hospital-queue}") String issuer,
                      @Value("${app.auth.access-token-minutes:15}") long accessTokenMinutes,
                      Clock clock) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        if (this.secret.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("app.security.jwt-secret must be at least 32 characters long");
        }
        if (DEV_SECRET.equals(secret)) {
            log.warn("Using the DEVELOPMENT JWT secret. Set the JWT_SECRET environment variable in every real deployment.");
        }
        this.issuer = issuer;
        this.accessTokenSeconds = accessTokenMinutes * 60;
        this.clock = clock;
    }

    /** How long an access token lives, in seconds. */
    public long accessTokenSeconds() {
        return accessTokenSeconds;
    }

    /**
     * Creates a signed access token for the user.
     *
     * @param user who the token is for
     * @return the compact token string
     */
    public String issueAccessToken(AuthenticatedUser user) {
        Instant now = Instant.now(clock);
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .subject(user.userId().toString())
                .issuer(issuer)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(accessTokenSeconds)))
                .jwtID(UUID.randomUUID().toString())
                .claim("role", user.role().name());
        addIfPresent(claims, "hospitalId", user.hospitalId());
        addIfPresent(claims, "pharmacyId", user.pharmacyId());
        addIfPresent(claims, "patientId", user.patientId());
        addIfPresent(claims, "doctorId", user.doctorId());
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(),
                    claims.build());
            jwt.sign(new MACSigner(secret));
            return jwt.serialize();
        } catch (JOSEException failure) {
            throw new IllegalStateException("Could not sign the access token", failure);
        }
    }

    /**
     * Checks a token and returns who it belongs to.
     *
     * @param token the compact token string
     * @return the user the token was issued to
     * @throws InvalidTokenException when the token is not acceptable for any reason
     */
    public AuthenticatedUser verify(String token) {
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm()) || !jwt.verify(new MACVerifier(secret))) {
                throw new InvalidTokenException();
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            Date expiresAt = claims.getExpirationTime();
            if (!issuer.equals(claims.getIssuer()) || expiresAt == null || !expiresAt.toInstant().isAfter(Instant.now(clock))) {
                throw new InvalidTokenException();
            }
            return new AuthenticatedUser(
                    UUID.fromString(claims.getSubject()),
                    Role.valueOf(claims.getStringClaim("role")),
                    uuidClaim(claims, "hospitalId"),
                    uuidClaim(claims, "pharmacyId"),
                    uuidClaim(claims, "patientId"),
                    uuidClaim(claims, "doctorId"));
        } catch (ParseException | JOSEException | IllegalArgumentException | NullPointerException failure) {
            throw new InvalidTokenException();
        }
    }

    private static void addIfPresent(JWTClaimsSet.Builder claims, String name, UUID value) {
        if (value != null) {
            claims.claim(name, value.toString());
        }
    }

    private static UUID uuidClaim(JWTClaimsSet claims, String name) throws ParseException {
        String value = claims.getStringClaim(name);
        return value == null ? null : UUID.fromString(value);
    }
}
