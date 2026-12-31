package com.hospitalqueue.auth.service;

/**
 * Delivers a sign-in code to a patient's phone. The real implementation (an SMS provider such as MSG91 or Twilio, with
 * the message template registered under India's DLT rules) is added later as a Spring bean implementing this interface. Until
 * then, development uses {@code app.auth.otp-stub-enabled=true} and production reports 503 {@code SMS_NOT_CONFIGURED}
 * instead of pretending to send.
 */
@FunctionalInterface
public interface OtpSender {

    /**
     * Sends the code. Implementations must never log the code.
     *
     * @param phoneNumber the destination, in the stored form ({@code +91} and ten digits)
     * @param code        the six-digit code
     */
    void send(String phoneNumber, String code);
}
