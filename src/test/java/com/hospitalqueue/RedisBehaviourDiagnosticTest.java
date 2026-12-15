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
import org.springframework.data.redis.core.StringRedisTemplate;

import com.hospitalqueue.common.config.CacheNames;

/**
 * Measures how the REAL Redis behaves on this machine (Docker must be running), 300 times each, calling Redis and the
 * cache directly so nothing is hidden. If the application's cache ever returns stale data, these tests say whether the
 * cause is slow round trips, lost writes or missed evictions, with numbers in the failure message.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RedisBehaviourDiagnosticTest {

    private static final int ROUNDS = 300;

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private StringRedisTemplate redis;

    private Cache cache() {
        return Objects.requireNonNull(cacheManager.getCache(CacheNames.QUEUE));
    }

    @Test
    void rawRedisRoundTripsAreFast() {
        long slowest = 0;
        long total = 0;
        for (int i = 0; i < ROUNDS; i++) {
            String key = "diagnostic:raw:" + UUID.randomUUID();
            long start = System.nanoTime();
            redis.opsForValue().set(key, "value");
            String read = redis.opsForValue().get(key);
            long millis = (System.nanoTime() - start) / 1_000_000;
            redis.delete(key);

            assertThat(read).as("value read straight after SET, round %d", i).isEqualTo("value");
            slowest = Math.max(slowest, millis);
            total += millis;
        }

        assertThat(slowest)
                .as("slowest SET+GET round trip in ms (average %d ms over %d rounds); the application's timeout is 500 ms",
                        total / ROUNDS, ROUNDS)
                .isLessThan(400);
    }

    @Test
    void aCachedValueIsReadableAtOnceEveryTime() {
        int missing = 0;
        for (int i = 0; i < ROUNDS; i++) {
            String key = "diagnostic:put:" + UUID.randomUUID();
            cache().put(key, "value");
            if (cache().get(key, String.class) == null) {
                missing++;
            }
            cache().evict(key);
        }

        assertThat(missing).as("values that were NOT readable straight after put() in %d rounds", ROUNDS).isZero();
    }

    @Test
    void anEvictedValueIsGoneAtOnceEveryTime() {
        int stillThere = 0;
        for (int i = 0; i < ROUNDS; i++) {
            String key = "diagnostic:evict:" + UUID.randomUUID();
            cache().put(key, "value");
            cache().evict(key);
            if (cache().get(key, String.class) != null) {
                stillThere++;
            }
        }

        assertThat(stillThere).as("values still readable straight after evict() in %d rounds", ROUNDS).isZero();
    }
}
