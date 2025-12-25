// Unit tests for TokenBucketLimiter — equivalent to Go's token_bucket_test.go.
package com.sumedh.ratelimiter.limiter;

import com.sumedh.ratelimiter.storage.MemoryStorage;
import org.junit.jupiter.api.*;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class TokenBucketLimiterTest {

    private MemoryStorage store;

    @BeforeEach
    void setUp() {
        store = new MemoryStorage();
    }

    @AfterEach
    void tearDown() {
        store.shutdown();
    }

    @Test
    @DisplayName("Should allow requests within burst capacity")
    void allowWithinBurst() {
        RateLimiterConfig config = new RateLimiterConfig(10, Duration.ofSeconds(1), 5);
        TokenBucketLimiter limiter = new TokenBucketLimiter(store, config);

        // Should allow up to 5 requests (burst)
        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.allow("user1"), "Request " + (i + 1) + " should be allowed");
        }
    }

    @Test
    @DisplayName("Should deny requests when bucket is empty")
    void denyWhenEmpty() {
        RateLimiterConfig config = new RateLimiterConfig(10, Duration.ofSeconds(1), 3);
        TokenBucketLimiter limiter = new TokenBucketLimiter(store, config);

        // Consume all 3 tokens
        for (int i = 0; i < 3; i++) {
            assertTrue(limiter.allow("user1"));
        }

        // Next request should be denied
        assertFalse(limiter.allow("user1"), "Should deny after bucket is empty");
    }

    @Test
    @DisplayName("Should refill tokens over time")
    void refillsOverTime() throws InterruptedException {
        RateLimiterConfig config = new RateLimiterConfig(10, Duration.ofSeconds(1), 2);
        TokenBucketLimiter limiter = new TokenBucketLimiter(store, config);

        // Use both tokens
        assertTrue(limiter.allow("user1"));
        assertTrue(limiter.allow("user1"));
        assertFalse(limiter.allow("user1"));

        // Wait for tokens to refill (~200ms = 2 tokens at 10/sec rate)
        Thread.sleep(250);
        assertTrue(limiter.allow("user1"), "Should have refilled tokens");
    }

    @Test
    @DisplayName("AllowN should consume multiple tokens at once")
    void allowNConsumesMultiple() {
        RateLimiterConfig config = new RateLimiterConfig(10, Duration.ofSeconds(1), 10);
        TokenBucketLimiter limiter = new TokenBucketLimiter(store, config);

        assertTrue(limiter.allowN("user1", 5), "Should allow consuming 5 tokens");
        assertTrue(limiter.allowN("user1", 5), "Should allow consuming 5 more");
        assertFalse(limiter.allowN("user1", 1), "Should deny — bucket empty");
    }

    @Test
    @DisplayName("Different keys should be independent")
    void independentKeys() {
        RateLimiterConfig config = new RateLimiterConfig(10, Duration.ofSeconds(1), 2);
        TokenBucketLimiter limiter = new TokenBucketLimiter(store, config);

        assertTrue(limiter.allow("user1"));
        assertTrue(limiter.allow("user1"));
        assertFalse(limiter.allow("user1"));

        // user2 should still have its own bucket
        assertTrue(limiter.allow("user2"), "user2 should be independent");
    }

    @Test
    @DisplayName("Reset should refill the bucket")
    void resetRefillsBucket() {
        RateLimiterConfig config = new RateLimiterConfig(10, Duration.ofSeconds(1), 2);
        TokenBucketLimiter limiter = new TokenBucketLimiter(store, config);

        assertTrue(limiter.allow("user1"));
        assertTrue(limiter.allow("user1"));
        assertFalse(limiter.allow("user1"));

        limiter.reset("user1");
        assertTrue(limiter.allow("user1"), "Should allow after reset");
    }

    @Test
    @DisplayName("GetStats returns correct values")
    void getStatsReturnsCorrectValues() {
        RateLimiterConfig config = new RateLimiterConfig(10, Duration.ofSeconds(1), 5);
        TokenBucketLimiter limiter = new TokenBucketLimiter(store, config);

        RateLimitStats stats = limiter.getStats("newuser");
        assertEquals(5, stats.getLimit());
        assertEquals(5, stats.getRemaining());
        assertNotNull(stats.getResetAt());
    }
}
