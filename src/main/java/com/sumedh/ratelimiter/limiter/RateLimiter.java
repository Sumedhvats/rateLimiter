// Core interface that all 4 rate-limiting algorithms implement — equivalent to Go's Limiter interface.
package com.sumedh.ratelimiter.limiter;

/**
 * Common contract for every rate-limiting algorithm.
 * <p>
 * Implementations: TokenBucketLimiter, FixedWindowLimiter,
 * SlidingWindowLimiter, LeakyBucketLimiter.
 */
public interface RateLimiter {

    /**
     * Check if a single request (n=1) is allowed for the given key.
     *
     * @param key unique identifier (e.g. IP address, user-id)
     * @return true if the request is permitted
     */
    boolean allow(String key);

    /**
     * Check if {@code n} requests are allowed for the given key.
     *
     * @param key unique identifier
     * @param n   number of tokens/requests to consume
     * @return true if the request is permitted
     */
    boolean allowN(String key, int n);

    /**
     * Clear all rate-limit state for the given key.
     */
    void reset(String key);

    /**
     * Return a snapshot of the current rate-limit statistics for the key.
     */
    RateLimitStats getStats(String key);
}
