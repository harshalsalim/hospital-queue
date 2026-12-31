package com.hospitalqueue.auth.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.hospitalqueue.auth.entity.AppUser;
import com.hospitalqueue.auth.entity.Role;

/**
 * Data access for login accounts. The failure counter and the lock are changed by single atomic UPDATE statements, so
 * several simultaneous wrong passwords are all counted and none is lost.
 *
 * <p>Each UPDATE method carries its own {@code @Transactional}: the sign-in service deliberately runs outside a transaction
 * (password hashing is slow and must not hold a database connection), and an update query cannot run without one.
 */
public interface AppUserRepository extends JpaRepository<AppUser, UUID> {

    /** Finds an account by its (already normalized, lower-case) email. */
    Optional<AppUser> findByEmail(String email);

    /** Finds the account of a patient (patients have at most one). */
    Optional<AppUser> findByPatientId(UUID patientId);

    /** True when at least one account has the given role. */
    boolean existsByRole(Role role);

    /**
     * Counts one more failed sign-in. When the count reaches {@code maxAttempts} the account is locked for
     * {@code lockSeconds}. If an earlier lock has already expired, counting starts again from 1.
     *
     * @return the number of accounts updated (1)
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE app_user SET
                failed_login_count = CASE WHEN locked_until IS NOT NULL AND locked_until <= now()
                                          THEN 1 ELSE failed_login_count + 1 END,
                locked_until = CASE
                    WHEN (CASE WHEN locked_until IS NOT NULL AND locked_until <= now()
                               THEN 1 ELSE failed_login_count + 1 END) >= :maxAttempts
                        THEN now() + make_interval(secs => :lockSeconds)
                    WHEN locked_until IS NOT NULL AND locked_until <= now() THEN NULL
                    ELSE locked_until END,
                updated_at = now()
            WHERE id = :id
            """, nativeQuery = true)
    int recordFailedLogin(@Param("id") UUID id, @Param("maxAttempts") int maxAttempts, @Param("lockSeconds") int lockSeconds);

    /**
     * Clears the failure counter and any expired lock after a successful sign-in.
     *
     * @return the number of accounts updated (0 when there was nothing to clear)
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "UPDATE app_user SET failed_login_count = 0, locked_until = NULL, updated_at = now() "
            + "WHERE id = :id AND (failed_login_count <> 0 OR locked_until IS NOT NULL)", nativeQuery = true)
    int recordSuccessfulLogin(@Param("id") UUID id);
}
