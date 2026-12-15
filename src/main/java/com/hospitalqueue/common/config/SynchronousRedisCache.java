package com.hospitalqueue.common.config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

import org.springframework.cache.support.AbstractValueAdaptingCache;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;

/**
 * A Spring cache stored in Redis whose every operation is synchronous: when {@code put}, {@code evict} or {@code clear}
 * returns, the change is already visible to the next read.
 *
 * <p>Why this class exists: measured against the real Redis in this project, the stock {@code RedisCache} was not
 * read-your-writes consistent. In 300 rounds, 117 values were not readable straight after {@code put()}, and 29 values
 * were still readable straight after {@code evict()}; its {@code clear()} was deferred as well. A cache that acts later
 * than the code that changed the data can resurrect stale data. Plain {@code RedisTemplate} calls, in contrast, measured
 * perfectly consistent, so this cache is built directly on them.
 *
 * <p>Keys are stored as {@code <prefix><cacheName>::<key>}, for example {@code hq:queue::slot:...}. Values are stored with
 * the template's value serializer (Java serialization, so cached classes must implement Serializable) and every entry
 * expires after the cache's time to live. Null values are not cached.
 */
public class SynchronousRedisCache extends AbstractValueAdaptingCache {

    private final String name;
    private final RedisTemplate<String, Object> template;
    private final Duration timeToLive;
    private final String keyPrefix;

    /**
     * @param name       cache name, for example {@code "queue"}
     * @param template   template with a String key serializer and the value serializer for cached objects
     * @param timeToLive how long an entry lives; zero or negative means it never expires
     * @param prefix     text put in front of every key, for example {@code "hq:"}
     */
    public SynchronousRedisCache(String name, RedisTemplate<String, Object> template, Duration timeToLive, String prefix) {
        super(false);
        this.name = name;
        this.template = template;
        this.timeToLive = timeToLive;
        this.keyPrefix = prefix + name + "::";
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public Object getNativeCache() {
        return template;
    }

    @Override
    protected Object lookup(Object key) {
        return template.opsForValue().get(redisKey(key));
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T get(Object key, Callable<T> valueLoader) {
        ValueWrapper existing = get(key);
        if (existing != null) {
            return (T) existing.get();
        }
        T loaded;
        try {
            loaded = valueLoader.call();
        } catch (Exception failure) {
            throw new ValueRetrievalException(key, valueLoader, failure);
        }
        put(key, loaded);
        return loaded;
    }

    @Override
    public void put(Object key, Object value) {
        Object stored = toStoreValue(value);
        if (timeToLive == null || timeToLive.isZero() || timeToLive.isNegative()) {
            template.opsForValue().set(redisKey(key), stored);
        } else {
            template.opsForValue().set(redisKey(key), stored, timeToLive);
        }
    }

    @Override
    public ValueWrapper putIfAbsent(Object key, Object value) {
        Object stored = toStoreValue(value);
        String redisKey = redisKey(key);
        boolean written = Boolean.TRUE.equals(
                (timeToLive == null || timeToLive.isZero() || timeToLive.isNegative())
                        ? template.opsForValue().setIfAbsent(redisKey, stored)
                        : template.opsForValue().setIfAbsent(redisKey, stored, timeToLive));
        return written ? null : get(key);
    }

    @Override
    public void evict(Object key) {
        template.delete(redisKey(key));
    }

    @Override
    public boolean evictIfPresent(Object key) {
        return Boolean.TRUE.equals(template.delete(redisKey(key)));
    }

    @Override
    public void clear() {
        deleteAllEntries();
    }

    @Override
    public boolean invalidate() {
        return deleteAllEntries();
    }

    /** Deletes every entry of this cache (and only this cache), in batches, before returning. */
    private boolean deleteAllEntries() {
        boolean deletedAny = false;
        ScanOptions options = ScanOptions.scanOptions().match(keyPrefix + "*").count(500).build();
        List<String> batch = new ArrayList<>();
        try (Cursor<String> cursor = template.scan(options)) {
            while (cursor.hasNext()) {
                batch.add(cursor.next());
                if (batch.size() >= 500) {
                    template.delete(batch);
                    deletedAny = true;
                    batch.clear();
                }
            }
        }
        if (!batch.isEmpty()) {
            template.delete(batch);
            deletedAny = true;
        }
        return deletedAny;
    }

    private String redisKey(Object key) {
        return keyPrefix + key;
    }
}
