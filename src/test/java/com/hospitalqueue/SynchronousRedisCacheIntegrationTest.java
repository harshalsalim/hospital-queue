package com.hospitalqueue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.Serializable;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.Cache;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializer;

import com.hospitalqueue.common.config.SynchronousRedisCache;

/**
 * Tests {@link SynchronousRedisCache} against a REAL Redis (Docker must be running): every operation must take effect
 * before it returns, entries expire, caches do not touch each other, and null is refused. Each test uses caches with a
 * unique name, so tests cannot disturb one another or the application's own caches.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class SynchronousRedisCacheIntegrationTest {

    private record Sample(String text, int number) implements Serializable {
    }

    @Autowired
    private RedisConnectionFactory connectionFactory;

    private RedisTemplate<String, Object> template() {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);
        template.setKeySerializer(RedisSerializer.string());
        template.setValueSerializer(RedisSerializer.java(getClass().getClassLoader()));
        template.afterPropertiesSet();
        return template;
    }

    private SynchronousRedisCache newCache(Duration timeToLive) {
        return new SynchronousRedisCache("test-" + UUID.randomUUID(), template(), timeToLive, "hq:");
    }

    @Test
    void aStoredObjectIsReadBackEqualAndAtOnce() {
        SynchronousRedisCache cache = newCache(Duration.ofMinutes(5));

        cache.put("key", new Sample("hello", 7));

        assertThat(cache.get("key", Sample.class)).isEqualTo(new Sample("hello", 7));
        assertThat(cache.get("key")).isNotNull();
        assertThat(cache.get("missing")).isNull();
        assertThat(cache.get("missing", Sample.class)).isNull();
    }

    @Test
    void everyPutIsReadableStraightAfterwardsInThreeHundredRounds() {
        SynchronousRedisCache cache = newCache(Duration.ofMinutes(5));
        int missing = 0;
        for (int i = 0; i < 300; i++) {
            String key = "k" + i;
            cache.put(key, "v" + i);
            if (cache.get(key, String.class) == null) {
                missing++;
            }
        }

        assertThat(missing).as("values not readable straight after put()").isZero();
    }

    @Test
    void everyEvictionIsEffectiveStraightAfterwardsInThreeHundredRounds() {
        SynchronousRedisCache cache = newCache(Duration.ofMinutes(5));
        int stillThere = 0;
        for (int i = 0; i < 300; i++) {
            String key = "k" + i;
            cache.put(key, "v" + i);
            cache.evict(key);
            if (cache.get(key, String.class) != null) {
                stillThere++;
            }
        }

        assertThat(stillThere).as("values still readable straight after evict()").isZero();
    }

    @Test
    void evictingOneKeyKeepsTheOthers() {
        SynchronousRedisCache cache = newCache(Duration.ofMinutes(5));
        cache.put("a", "1");
        cache.put("b", "2");

        assertThat(cache.evictIfPresent("a")).isTrue();
        assertThat(cache.evictIfPresent("a")).isFalse();

        assertThat(cache.get("a", String.class)).isNull();
        assertThat(cache.get("b", String.class)).isEqualTo("2");
    }

    @Test
    void clearAndInvalidateRemoveEveryEntryOfThatCacheAtOnceAndLeaveOtherCachesAlone() {
        SynchronousRedisCache target = newCache(Duration.ofMinutes(5));
        SynchronousRedisCache other = newCache(Duration.ofMinutes(5));
        for (int i = 0; i < 600; i++) {
            target.put("k" + i, "v");
        }
        other.put("keep", "me");

        target.clear();

        assertThat(target.get("k0", String.class)).isNull();
        assertThat(target.get("k599", String.class)).isNull();
        assertThat(other.get("keep", String.class)).isEqualTo("me");

        target.put("again", "x");
        assertThat(target.invalidate()).isTrue();
        assertThat(target.get("again", String.class)).isNull();
        assertThat(target.invalidate()).isFalse();
    }

    @Test
    void putIfAbsentKeepsTheFirstValue() {
        SynchronousRedisCache cache = newCache(Duration.ofMinutes(5));

        assertThat(cache.putIfAbsent("key", "first")).isNull();
        Cache.ValueWrapper existing = cache.putIfAbsent("key", "second");

        assertThat(existing).isNotNull();
        assertThat(existing.get()).isEqualTo("first");
        assertThat(cache.get("key", String.class)).isEqualTo("first");
    }

    @Test
    void getWithALoaderLoadsOnlyOnceAndWrapsLoaderFailures() {
        SynchronousRedisCache cache = newCache(Duration.ofMinutes(5));
        int[] loads = {0};

        String first = cache.get("key", () -> {
            loads[0]++;
            return "loaded";
        });
        String second = cache.get("key", () -> {
            loads[0]++;
            return "loaded again";
        });

        assertThat(first).isEqualTo("loaded");
        assertThat(second).isEqualTo("loaded");
        assertThat(loads[0]).isEqualTo(1);
        assertThatThrownBy(() -> cache.get("broken", () -> {
            throw new IllegalStateException("loader failed");
        })).isInstanceOf(Cache.ValueRetrievalException.class);
        assertThat(cache.get("broken", String.class)).isNull();
    }

    @Test
    void entriesExpireAfterTheirTimeToLive() throws Exception {
        SynchronousRedisCache cache = newCache(Duration.ofSeconds(1));
        cache.put("short-lived", "value");
        assertThat(cache.get("short-lived", String.class)).isEqualTo("value");

        Thread.sleep(1600);

        assertThat(cache.get("short-lived", String.class)).isNull();
    }

    @Test
    void aZeroTimeToLiveMeansTheEntryNeverExpires() {
        SynchronousRedisCache cache = newCache(Duration.ZERO);

        cache.put("forever", "value");

        assertThat(cache.get("forever", String.class)).isEqualTo("value");
        assertThat(cache.putIfAbsent("forever", "other").get()).isEqualTo("value");
    }

    @Test
    void nullValuesAreRefused() {
        SynchronousRedisCache cache = newCache(Duration.ofMinutes(5));

        assertThatThrownBy(() -> cache.put("key", null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(cache.get("key")).isNull();
    }
}
