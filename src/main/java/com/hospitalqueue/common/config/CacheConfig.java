package com.hospitalqueue.common.config;

import java.time.Duration;
import java.util.Map;

import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializer;

/**
 * Redis cache setup for read-heavy, rarely-changing data.
 *
 * <ul>
 *   <li>Caches are {@link SynchronousRedisCache}s: every put, eviction and clear is visible to the next read, which the
 *       stock Redis cache did not guarantee in this project's measurements.</li>
 *   <li>Every entry expires (TTL). The live queue snapshot lives only 3 seconds, because it describes a queue that moves.</li>
 *   <li>Puts and evictions made inside a database transaction are applied only after it commits, so a rolled-back change
 *       never reaches the cache.</li>
 *   <li>Lists are invalidated with version tokens (see {@link CacheVersions}), not by clearing everything.</li>
 *   <li>Values are cached as Java-serialized DTO records, so cached classes must implement Serializable. Entities are never
 *       cached.</li>
 *   <li>The serializer uses this class's class loader, which avoids ClassCastException with Spring DevTools restarts.</li>
 * </ul>
 *
 * <p>If Redis is down, {@link CacheErrorConfig} makes reads fall through to the database.
 */
@Configuration
@EnableCaching
public class CacheConfig {

    private static final Duration DEFAULT_TTL = Duration.ofMinutes(10);
    private static final Duration SPECIALTY_TTL = Duration.ofHours(1);
    private static final Duration QUEUE_TTL = Duration.ofSeconds(3);
    private static final Duration VERSIONS_TTL = Duration.ofHours(24);

    @Bean
    public CacheManager cacheManager(RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);
        template.setKeySerializer(RedisSerializer.string());
        template.setValueSerializer(RedisSerializer.java(CacheConfig.class.getClassLoader()));
        template.afterPropertiesSet();

        Map<String, Duration> timeToLive = Map.of(
                CacheNames.SPECIALTIES, SPECIALTY_TTL,
                CacheNames.QUEUE, QUEUE_TTL,
                CacheNames.VERSIONS, VERSIONS_TTL);

        SynchronousRedisCacheManager manager = new SynchronousRedisCacheManager(template, DEFAULT_TTL, timeToLive, "hq:");
        manager.setTransactionAware(true);
        return manager;
    }
}
