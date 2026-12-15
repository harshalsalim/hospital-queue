package com.hospitalqueue.common.config;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Collection;

import org.springframework.cache.Cache;
import org.springframework.cache.transaction.AbstractTransactionSupportingCacheManager;
import org.springframework.data.redis.core.RedisTemplate;

/**
 * Creates {@link SynchronousRedisCache} instances on demand, one per cache name, each with its own time to live.
 * With {@code setTransactionAware(true)} puts and evictions made inside a database transaction are applied only after it
 * commits, so a rolled-back change never reaches the cache.
 */
public class SynchronousRedisCacheManager extends AbstractTransactionSupportingCacheManager {

    private final RedisTemplate<String, Object> template;
    private final Duration defaultTimeToLive;
    private final Map<String, Duration> timeToLiveByCache;
    private final String keyPrefix;

    /**
     * @param template          template used by every cache
     * @param defaultTimeToLive time to live of caches that have no entry in {@code timeToLiveByCache}
     * @param timeToLiveByCache time to live per cache name
     * @param keyPrefix         text put in front of every Redis key, for example {@code "hq:"}
     */
    public SynchronousRedisCacheManager(RedisTemplate<String, Object> template, Duration defaultTimeToLive,
                                        Map<String, Duration> timeToLiveByCache, String keyPrefix) {
        this.template = template;
        this.defaultTimeToLive = defaultTimeToLive;
        this.timeToLiveByCache = timeToLiveByCache;
        this.keyPrefix = keyPrefix;
    }

    @Override
    protected Collection<? extends Cache> loadCaches() {
        return List.of();
    }

    @Override
    protected Cache getMissingCache(String name) {
        return new SynchronousRedisCache(name, template, timeToLiveByCache.getOrDefault(name, defaultTimeToLive), keyPrefix);
    }
}
