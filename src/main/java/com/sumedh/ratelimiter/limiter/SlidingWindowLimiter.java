// Sliding Window algorithm — weighted blend of current + previous window, fixes boundary burst.
package com.sumedh.ratelimiter.limiter;

import com.sumedh.ratelimiter.storage.RedisStorage;
import com.sumedh.ratelimiter.storage.Storage;

import java.time.Duration;
import java.time.Instant;

/**
 * Sliding Window Counter rate limiter.
 * <p>
 * Combines the current window count with a weighted portion of the previous window:
 * <pre>
 *   weightedCount = ceil(previousCount × weight + currentCount)
 *   where weight = 1 - (elapsed_in_current_window / window_size)
 * </pre>
 * This eliminates the "boundary burst" problem of Fixed Window while keeping
 * memory usage at just 2 counters (current + previous).
 * <p>
 * Recommended algorithm for most production use cases.
 */
public class SlidingWindowLimiter implements RateLimiter {

    private final Storage storage;
    private final RateLimiterConfig config;

    public SlidingWindowLimiter(Storage storage, RateLimiterConfig config) {
        this.storage = storage;
        this.config = config;
    }

    @Override
    public boolean allow(String key) {
        return allowN(key, 1);
    }

    @Override
    public boolean allowN(String key, int n) {
        Instant now = Instant.now();
        long windowSeconds = config.getWindow().getSeconds();
        long nowEpoch = now.getEpochSecond();

        // Truncate to window boundary — same as Go's now.Truncate(window)
        long windowStart = (nowEpoch / windowSeconds) * windowSeconds;
        long prevStart = windowStart - windowSeconds;

        String currWinKey = key + ":" + windowStart;
        String prevWinKey = key + ":" + prevStart;

        if (storage instanceof RedisStorage redisStorage) {
            long elapsed = nowEpoch - windowStart;
            double weight = 1.0 - ((double) elapsed / windowSeconds);
            return redisStorage.slidingWindowIncrement(
                    currWinKey, prevWinKey, config.getRate(), weight,
                    config.getWindow().multipliedBy(2)
            );
        }

        return allowNMemory(currWinKey, prevWinKey, now, windowStart, n);
    }

    private boolean allowNMemory(String currWinKey, String prevWinKey,
                                 Instant now, long windowStart, int n) {
        long windowSeconds = config.getWindow().getSeconds();
        Duration ttl = config.getWindow().multipliedBy(2);

        Object currData = storage.get(currWinKey);
        Object prevData = storage.get(prevWinKey);

        long currCount = currData != null ? (long) currData : 0;
        long prevCount = prevData != null ? (long) prevData : 0;

        long elapsed = now.getEpochSecond() - windowStart;
        double weight = 1.0 - ((double) elapsed / windowSeconds);
        weight = Math.max(0, Math.min(1, weight)); // clamp [0, 1]

        double weightedCount = Math.ceil(prevCount * weight + currCount);

        if (weightedCount + n > config.getRate()) {
            return false;
        }

        storage.increment(currWinKey, n, ttl);
        return true;
    }

    @Override
    public void reset(String key) {
        Instant now = Instant.now();
        long windowSeconds = config.getWindow().getSeconds();
        long windowStart = (now.getEpochSecond() / windowSeconds) * windowSeconds;
        long prevStart = windowStart - windowSeconds;

        storage.delete(key + ":" + windowStart);
        storage.delete(key + ":" + prevStart);
    }

    @Override
    public RateLimitStats getStats(String key) {
        Instant now = Instant.now();
        long windowSeconds = config.getWindow().getSeconds();
        long windowStart = (now.getEpochSecond() / windowSeconds) * windowSeconds;
        long prevStart = windowStart - windowSeconds;

        String currWinKey = key + ":" + windowStart;
        String prevWinKey = key + ":" + prevStart;

        Object currData = storage.get(currWinKey);
        Object prevData = storage.get(prevWinKey);

        long currCount = currData != null ? (long) currData : 0;
        long prevCount = prevData != null ? (long) prevData : 0;

        long elapsed = now.getEpochSecond() - windowStart;
        double weight = 1.0 - ((double) elapsed / windowSeconds);
        weight = Math.max(0, Math.min(1, weight));

        double weightedCount = Math.ceil(prevCount * weight + currCount);
        int remaining = Math.max(0, (int) (config.getRate() - (long) weightedCount));

        Instant resetAt = Instant.ofEpochSecond(windowStart + windowSeconds);
        return new RateLimitStats(config.getRate(), remaining, resetAt);
    }
}
