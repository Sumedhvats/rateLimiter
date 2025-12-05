// Configuration POJO shared by all algorithms — equivalent to Go's Config struct.
package com.sumedh.ratelimiter.limiter;

import java.time.Duration;

/**
 * Holds rate, window size, and burst capacity for any limiter algorithm.
 * <p>
 * Example: {@code new RateLimiterConfig(100, Duration.ofMinutes(1), 50)}
 * means 100 req/min with a burst of 50.
 */
public class RateLimiterConfig {

    private final int rate;
    private final Duration window;
    private final int burst;

    /**
     * @param rate   max requests per window (also used as default burst)
     * @param window time window (e.g. Duration.ofMinutes(1))
     * @param burst  max burst size (token-bucket specific)
     */
    public RateLimiterConfig(int rate, Duration window, int burst) {
        this.rate = rate;
        this.window = window;
        this.burst = burst;
    }

    /** Convenience constructor: burst defaults to rate. */
    public RateLimiterConfig(int rate, Duration window) {
        this(rate, window, rate);
    }

    public int getRate() {
        return rate;
    }

    public Duration getWindow() {
        return window;
    }

    public int getBurst() {
        return burst;
    }
}
