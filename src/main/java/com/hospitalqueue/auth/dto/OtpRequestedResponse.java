package com.hospitalqueue.auth.dto;

/**
 * The answer to a request for a sign-in code. It is identical whether or not the number belongs to a patient, so nobody can
 * use it to find out who is registered.
 *
 * @param devCode the code itself, filled in ONLY in development (OTP_STUB_ENABLED=true) for a registered patient, so the
 *                flow can be tried without an SMS provider; always null otherwise
 */
public record OtpRequestedResponse(String devCode) {
}
