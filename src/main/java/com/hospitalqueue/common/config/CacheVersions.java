package com.hospitalqueue.common.config;

import java.util.UUID;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;

/**
 * Invalidates a whole family of cached lists without deleting keys by pattern.
 *
 * <p>Cached list pages have many keys (one per page, size and filter), so "clear them all" normally means deleting by key
 * pattern, which is the least reliable cache operation. Instead, every list key embeds a <b>version token</b> of its
 * family: {@code 'v' + @cacheVersions.of('pharmacies') + ...}. A write evicts the family's single version entry
 * ({@code @CacheEvict(cacheNames = CacheNames.VERSIONS, key = "'pharmacies'")}, an ordinary single-key eviction). The next
 * read gets a fresh token, so every old list key becomes unreachable at once and simply expires by its own TTL.
 *
 * <p>If Redis is unreachable, the token is not remembered, so every read computes a new one and nothing is served from
 * the cache: the application falls back to the database.
 */
@Component("cacheVersions")
public class CacheVersions {

    /**
     * The current version token of a cache family. Stable until the family's entry in the {@link CacheNames#VERSIONS}
     * cache is evicted, after which a new token is created.
     *
     * @param family the cache family, normally the cache name, for example {@code "pharmacies"}
     * @return the current token
     */
    @Cacheable(cacheNames = CacheNames.VERSIONS, key = "#family")
    public String of(String family) {
        return UUID.randomUUID().toString();
    }
}
