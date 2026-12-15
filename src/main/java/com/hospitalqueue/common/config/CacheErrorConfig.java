package com.hospitalqueue.common.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.LoggingCacheErrorHandler;
import org.springframework.cache.interceptor.SimpleCacheErrorHandler;
import org.springframework.context.annotation.Configuration;

/**
 * Decides what happens when the cache fails.
 *
 * <p><b>Production (default):</b> the cache is optional. If Redis is slow or down, cache errors are logged (without stack
 * traces) and swallowed, so the request is answered from the database instead of failing.
 *
 * <p><b>Tests ({@code app.cache.fail-fast=true}):</b> cache errors are rethrown. A swallowed error is invisible: a lost
 * write or a missed eviction only shows up later as stale data. In tests that must be a loud failure with the real
 * exception.
 *
 * <p>Kept in its own class so it has no bean dependencies and starts early.
 */
@Configuration
public class CacheErrorConfig implements CachingConfigurer {

    private final boolean failFast;

    public CacheErrorConfig(@Value("${app.cache.fail-fast:false}") boolean failFast) {
        this.failFast = failFast;
    }

    @Override
    public CacheErrorHandler errorHandler() {
        return failFast ? new SimpleCacheErrorHandler() : new LoggingCacheErrorHandler(false);
    }
}
