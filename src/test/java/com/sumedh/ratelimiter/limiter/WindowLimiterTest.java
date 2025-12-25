// Unit tests for Fixed Window and Sliding Window — equivalent to Go's window_test.go.
package com.sumedh.ratelimiter.limiter;

import com.sumedh.ratelimiter.storage.MemoryStorage;
import org.junit.jupiter.api.*;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class WindowLimiterTest {

    private MemoryStorage store;

    @BeforeEach
    void setUp() {
        store = new MemoryStorage();
    }

    @AfterEach
    void tearDown() {
        store.shutdown();
    }

    // ── Fixed Window Tests ─────────────────────────────────────────────────

    @Test
    @DisplayName("FixedWindow: should allow requests within rate")
    void fixedWindowAllowsWithinRate() {
        RateLimiterConfig config = new RateLimiterConfig(5, Duration.ofSeconds(1));
        FixedWindowLimiter limiter = new FixedWindowLimiter(store, config);

        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.allow("user1"), "Request " + (i + 1) + " should pass");
        }
    }

    @Test
    @DisplayName("FixedWindow: should deny when rate exceeded")
    void fixedWindowDeniesExcess() {
        RateLimiterConfig config = new RateLimiterConfig(3, Duration.ofSeconds(1));
        FixedWindowLimiter limiter = new FixedWindowLimiter(store, config);

        assertTrue(limiter.allow("user1"));
        assertTrue(limiter.allow("user1"));
        assertTrue(limiter.allow("user1"));
        assertFalse(limiter.allow("user1"), "4th request should be denied");
    }

    @Test
    @DisplayName("FixedWindow: window resets after duration")
    void fixedWindowResets() throws InterruptedException {
        RateLimiterConfig config = new RateLimiterConfig(2, Duration.ofSeconds(1));
        FixedWindowLimiter limiter = new FixedWindowLimiter(store, config);

        assertTrue(limiter.allow("user1"));
        assertTrue(limiter.allow("user1"));
        assertFalse(limiter.allow("user1"));

        Thread.sleep(1100); // Wait for next window
        assertTrue(limiter.allow("user1"), "Should allow in next window");
    }

    @Test
    @DisplayName("FixedWindow: AllowN works correctly")
    void fixedWindowAllowN() {
        RateLimiterConfig config = new RateLimiterConfig(10, Duration.ofSeconds(1));
        FixedWindowLimiter limiter = new FixedWindowLimiter(store, config);

        assertTrue(limiter.allowN("user1", 5));
        assertTrue(limiter.allowN("user1", 5));
        assertFalse(limiter.allowN("user1", 1), "Should deny — limit reached");
    }

    // ── Sliding Window Tests ───────────────────────────────────────────────

    @Test
    @DisplayName("SlidingWindow: should allow requests within rate")
    void slidingWindowAllows() {
        RateLimiterConfig config = new RateLimiterConfig(5, Duration.ofSeconds(1));
        SlidingWindowLimiter limiter = new SlidingWindowLimiter(store, config);

        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.allow("user1"), "Request " + (i + 1) + " should pass");
        }
    }

    @Test
    @DisplayName("SlidingWindow: should deny excess requests")
    void slidingWindowDenies() {
        RateLimiterConfig config = new RateLimiterConfig(3, Duration.ofSeconds(1));
        SlidingWindowLimiter limiter = new SlidingWindowLimiter(store, config);

        assertTrue(limiter.allow("user1"));
        assertTrue(limiter.allow("user1"));
        assertTrue(limiter.allow("user1"));
        assertFalse(limiter.allow("user1"), "4th request should fail");
    }

    @Test
    @DisplayName("SlidingWindow: reset clears state")
    void slidingWindowReset() {
        RateLimiterConfig config = new RateLimiterConfig(2, Duration.ofSeconds(1));
        SlidingWindowLimiter limiter = new SlidingWindowLimiter(store, config);

        assertTrue(limiter.allow("user1"));
        assertTrue(limiter.allow("user1"));
        assertFalse(limiter.allow("user1"));

        limiter.reset("user1");
        assertTrue(limiter.allow("user1"), "Should allow after reset");
    }

    @Test
    @DisplayName("SlidingWindow: independent keys")
    void slidingWindowIndependentKeys() {
        RateLimiterConfig config = new RateLimiterConfig(2, Duration.ofSeconds(1));
        SlidingWindowLimiter limiter = new SlidingWindowLimiter(store, config);

        assertTrue(limiter.allow("user1"));
        assertTrue(limiter.allow("user1"));
        assertFalse(limiter.allow("user1"));

        assertTrue(limiter.allow("user2"), "user2 should be independent");
        assertTrue(limiter.allow("user2"), "user2 should still have capacity");
    }

    @Test
    @DisplayName("SlidingWindow: getStats returns sane values")
    void slidingWindowStats() {
        RateLimiterConfig config = new RateLimiterConfig(10, Duration.ofSeconds(1));
        SlidingWindowLimiter limiter = new SlidingWindowLimiter(store, config);

        limiter.allow("user1");
        limiter.allow("user1");
        limiter.allow("user1");

        RateLimitStats stats = limiter.getStats("user1");
        assertEquals(10, stats.getLimit());
        assertTrue(stats.getRemaining() <= 10);
        assertTrue(stats.getRemaining() >= 0);
    }

    // ── Leaky Bucket Tests ─────────────────────────────────────────────────

    @Test
    @DisplayName("LeakyBucket: should allow requests within capacity")
    void leakyBucketAllows() {
        RateLimiterConfig config = new RateLimiterConfig(10, Duration.ofSeconds(1), 5);
        LeakyBucketLimiter limiter = new LeakyBucketLimiter(store, config);

        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.allow("user1"), "Request " + (i + 1) + " should pass");
        }
    }

    @Test
    @DisplayName("LeakyBucket: should deny when bucket overflows")
    void leakyBucketDeniesOverflow() {
        RateLimiterConfig config = new RateLimiterConfig(10, Duration.ofSeconds(1), 3);
        LeakyBucketLimiter limiter = new LeakyBucketLimiter(store, config);

        assertTrue(limiter.allow("user1"));
        assertTrue(limiter.allow("user1"));
        assertTrue(limiter.allow("user1"));
        assertFalse(limiter.allow("user1"), "Should deny — bucket full");
    }

    @Test
    @DisplayName("LeakyBucket: drains over time")
    void leakyBucketDrains() throws InterruptedException {
        RateLimiterConfig config = new RateLimiterConfig(10, Duration.ofSeconds(1), 3);
        LeakyBucketLimiter limiter = new LeakyBucketLimiter(store, config);

        assertTrue(limiter.allow("user1"));
        assertTrue(limiter.allow("user1"));
        assertTrue(limiter.allow("user1"));
        assertFalse(limiter.allow("user1"));

        Thread.sleep(350); // Wait for some water to leak
        assertTrue(limiter.allow("user1"), "Should allow after draining");
    }
}
