// Fixed Window algorithm — counts requests in discrete time slots.
package com.sumedh.ratelimiter.limiter;

import com.sumedh.ratelimiter.storage.RedisStorage;
import com.sumedh.ratelimiter.storage.Storage;

import java.time.Duration;
import java.time.Instant;

/**
 * Fixed Window rate limiter.
 * <p>
 * Divides time into fixed-size windows (e.g. every minute starting at :00).
 * Each window has a counter. When counter exceeds the rate, requests are denied.
 * Counter resets automatically when the window rolls over.
 * <p>
 * Known limitation: "boundary burst" — a client can make {@code 2 × rate} requests
 * across the boundary of two windows. Use SlidingWindowLimiter to avoid this.
 */
public class FixedWindowLimiter implements RateLimiter {

    private final Storage storage;
    private final RateLimiterConfig config;

    public FixedWindowLimiter(Storage storage, RateLimiterConfig config) {
        this.storage = storage;
        this.config = config;
    }

    @Override
    public boolean allow(String key) {
        return allowN(key, 1);
    }

    @Override
    public boolean allowN(String key, int n) {
        long nowUnix = Instant.now().getEpochSecond();
        long windowSeconds = config.getWindow().getSeconds();
        long windowStart = (nowUnix / windowSeconds) * windowSeconds;

        // Window key = "user-123:1716595200" — same format as Go's key + strconv
        String windowKey = key + ":" + windowStart;

        if (storage instanceof RedisStorage redisStorage) {
            return redisStorage.fixedWindowIncrement(
                    windowKey, n, config.getRate(),
                    (int) windowSeconds * 2
            );
        }

        return allowNMemory(windowKey, n);
    }

    private boolean allowNMemory(String windowKey, int n) {
        Duration ttl = config.getWindow().multipliedBy(2);
        long newCount = storage.increment(windowKey, n, ttl);

        if (newCount <= config.getRate()) {
            return true;
        }

        // Rolled back — exceeded limit
        storage.increment(windowKey, -n, ttl);
        return false;
    }

    @Override
    public void reset(String key) {
        storage.delete(key);
    }

    @Override
    public RateLimitStats getStats(String key) {
        Instant now = Instant.now();
        long windowSeconds = config.getWindow().getSeconds();
        long windowStart = (now.getEpochSecond() / windowSeconds) * windowSeconds;

        String windowKey = key + ":" + windowStart;
        Object data = storage.get(windowKey);

        if (data == null) {
            return new RateLimitStats(config.getRate(), config.getRate(),
                    Instant.ofEpochSecond(windowStart + windowSeconds));
        }

        long count = (long) data;
        int remaining = Math.max(0, (int) (config.getRate() - count));
        Instant resetAt = Instant.ofEpochSecond(windowStart + windowSeconds);

        return new RateLimitStats(config.getRate(), remaining, resetAt);
    }
}
