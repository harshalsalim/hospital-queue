package com.hospitalqueue.auth.repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.hospitalqueue.auth.entity.OtpChallenge;

/**
 * Data access for phone-code challenges. Counting a guess and using a code are single atomic conditional UPDATEs, so
 * simultaneous guesses are all counted and a correct code can be used only once. Each UPDATE method carries its own
 * {@code @Transactional}.
 */
public interface OtpChallengeRepository extends JpaRepository<OtpChallenge, UUID> {

    /** How many codes were requested for the phone number since the given time (used for the request limit). */
    long countByPhoneNumberAndCreatedAtAfter(String phoneNumber, Instant since);

    /** The newest code for the phone number that has not been used yet. */
    Optional<OtpChallenge> findFirstByPhoneNumberAndConsumedAtIsNullOrderByCreatedAtDesc(String phoneNumber);

    /**
     * Marks every unused code of the phone number as used, so only the newest code works.
     *
     * @return the number of codes retired
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "UPDATE otp_challenge SET consumed_at = now() WHERE phone_number = :phone AND consumed_at IS NULL",
            nativeQuery = true)
    int consumeOpenChallenges(@Param("phone") String phone);

    /**
     * Counts one guess against a code, only while the code is unused and has guesses left.
     *
     * @return 1 when the guess was counted, 0 when the code is used up, already used or unknown
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "UPDATE otp_challenge SET attempts = attempts + 1 "
            + "WHERE id = :id AND consumed_at IS NULL AND attempts < :maxAttempts", nativeQuery = true)
    int countAttempt(@Param("id") UUID id, @Param("maxAttempts") int maxAttempts);

    /**
     * Uses a code, only if it has not been used yet.
     *
     * @return 1 when this call used it, 0 when it was already used (another request got there first)
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "UPDATE otp_challenge SET consumed_at = now() WHERE id = :id AND consumed_at IS NULL", nativeQuery = true)
    int consume(@Param("id") UUID id);
}
