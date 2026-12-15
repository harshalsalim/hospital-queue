package com.hospitalqueue;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Objects;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Import;

import com.hospitalqueue.common.config.CacheNames;
import com.hospitalqueue.common.config.CacheVersions;

/**
 * Checks the REAL Redis cache directly (Docker must be running), so it never hides a cache error the way the
 * application does. It covers the operations the application relies on: storing, evicting one key, invalidating, and the
 * version-token mechanism that invalidates whole families of cached lists.
 *
 * <p>It deliberately does NOT test {@code Cache.clear()}. Against Redis, {@code clear()} is deferred: entries stay visible
 * for a moment and are removed later, which can even delete entries stored in the meantime. That is why the application
 * never uses it (no {@code allEntries = true} anywhere) and uses version tokens instead.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class CacheEvictionDiagnosticTest {

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private CacheVersions cacheVersions;

    private Cache pharmacies() {
        return Objects.requireNonNull(cacheManager.getCache(CacheNames.PHARMACIES));
    }

    private static String key() {
        return "diagnostic:" + UUID.randomUUID();
    }

    @Test
    void anEntryCanBeStoredAndReadBack() {
        String key = key();

        pharmacies().put(key, "value");

        assertThat(pharmacies().get(key, String.class)).isEqualTo("value");
        pharmacies().evict(key);
    }

    @Test
    void evictingOneKeyRemovesOnlyThatKeyAtOnce() {
        String evicted = key();
        String kept = key();
        pharmacies().put(evicted, "a");
        pharmacies().put(kept, "b");

        pharmacies().evict(evicted);

        assertThat(pharmacies().get(evicted, String.class)).isNull();
        assertThat(pharmacies().get(kept, String.class)).isEqualTo("b");
        pharmacies().evict(kept);
    }

    @Test
    void theVersionTokenOfAFamilyIsStableUntilItsEntryIsEvictedAndThenChanges() {
        String family = "diagnostic-" + UUID.randomUUID();
        Cache versions = Objects.requireNonNull(cacheManager.getCache(CacheNames.VERSIONS));

        String first = cacheVersions.of(family);

        assertThat(cacheVersions.of(family)).isEqualTo(first);
        versions.evict(family);
        String second = cacheVersions.of(family);
        assertThat(second).isNotEqualTo(first);
        assertThat(cacheVersions.of(family)).isEqualTo(second);
        versions.evict(family);
    }
}
