package com.hospitalqueue.pharmacy.dto;

import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

/**
 * A pharmacy as returned by the API. Serializable because it is stored in the Redis cache.
 *
 * @param id         pharmacy id
 * @param hospitalId owning hospital for an in-house pharmacy, otherwise null
 * @param name       pharmacy name
 * @param inHouse    true for a hospital's own pharmacy
 * @param createdAt  creation time (UTC)
 */
public record PharmacyResponse(UUID id, UUID hospitalId, String name, boolean inHouse, Instant createdAt)
        implements Serializable {
}
