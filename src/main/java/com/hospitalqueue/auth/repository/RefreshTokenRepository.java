package com.hospitalqueue.auth.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.hospitalqueue.auth.entity.RefreshToken;

/**
 * Data access for refresh tokens. Revoking is one atomic conditional UPDATE, so a token can be consumed by only one of
 * several simultaneous requests. Each UPDATE method carries its own {@code @Transactional} because update queries cannot run
 * without one.
 */
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    /** Finds a token by the SHA-256 hash of its text. */
    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /**
     * Revokes one token, only if it is not revoked yet.
     *
     * @return 1 when this call revoked it, 0 when it was already revoked (someone used it first) or does not exist
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "UPDATE refresh_token SET revoked_at = now() WHERE id = :id AND revoked_at IS NULL", nativeQuery = true)
    int revoke(@Param("id") UUID id);

    /**
     * Revokes every still-valid token of one sign-in's family.
     *
     * @return the number of tokens revoked
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "UPDATE refresh_token SET revoked_at = now() WHERE family_id = :familyId AND revoked_at IS NULL",
            nativeQuery = true)
    int revokeFamily(@Param("familyId") UUID familyId);
}
