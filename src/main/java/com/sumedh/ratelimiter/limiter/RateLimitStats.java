// Immutable snapshot of rate-limit state — equivalent to Go's stats struct.
package com.sumedh.ratelimiter.limiter;

import java.time.Instant;

/**
 * Read-only snapshot of the current rate-limit counters for a specific key.
 * Used to populate X-RateLimit-* HTTP response headers.
 */
public class RateLimitStats {

    private final int limit;
    private final int remaining;
    private final Instant resetAt;

    public RateLimitStats(int limit, int remaining, Instant resetAt) {
        this.limit = limit;
        this.remaining = remaining;
        this.resetAt = resetAt;
    }

    /** Configured maximum requests in the window. */
    public int getLimit() {
        return limit;
    }

    /** How many requests the client still has left. */
    public int getRemaining() {
        return remaining;
    }

    /** When the window resets (epoch-based). */
    public Instant getResetAt() {
        return resetAt;
    }

    @Override
    public String toString() {
        return "RateLimitStats{limit=" + limit
                + ", remaining=" + remaining
                + ", resetAt=" + resetAt + "}";
    }
}
