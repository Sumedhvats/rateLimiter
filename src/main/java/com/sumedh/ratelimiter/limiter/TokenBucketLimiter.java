// Token Bucket algorithm — refills tokens over time, allows bursts up to capacity.
package com.sumedh.ratelimiter.limiter;

import com.sumedh.ratelimiter.storage.RedisStorage;
import com.sumedh.ratelimiter.storage.Storage;

import java.time.Duration;
import java.time.Instant;

/**
 * Token Bucket rate limiter.
 * <p>
 * Tokens are added at a constant rate ({@code rate / window}).
 * Each request consumes one or more tokens. Requests are denied when the bucket is empty.
 * Supports burst handling — the bucket can hold up to {@code burst} tokens.
 * <p>
 * Thread-safe: relies on the underlying Storage implementation for atomicity
 * (CAS loop for memory, Lua script for Redis).
 */
public class TokenBucketLimiter implements RateLimiter {

    /** Internal state stored per key in MemoryStorage. */
    private static class Bucket {
        double tokens;
        Instant lastRefillTime;
        int capacity;
        double refillRate;

        Bucket(double tokens, Instant lastRefillTime, int capacity, double refillRate) {
            this.tokens = tokens;
            this.lastRefillTime = lastRefillTime;
            this.capacity = capacity;
            this.refillRate = refillRate;
        }

        /** Return a defensive copy so CAS comparisons work correctly. */
        Bucket copy() {
            return new Bucket(tokens, lastRefillTime, capacity, refillRate);
        }
    }

    private final Storage storage;
    private final RateLimiterConfig config;

    public TokenBucketLimiter(Storage storage, RateLimiterConfig config) {
        this.storage = storage;
        this.config = config;
    }

    @Override
    public boolean allow(String key) {
        return allowN(key, 1);
    }

    @Override
    public boolean allowN(String key, int n) {
        // If Redis backend, delegate to Lua script for atomicity
        if (storage instanceof RedisStorage redisStorage) {
            return allowNRedis(redisStorage, key, n);
        }
        return allowNMemory(key, n);
    }

    /** Redis path — single Lua script call, no Java-side locking needed. */
    private boolean allowNRedis(RedisStorage redis, String key, int n) {
        long now = Instant.now().getEpochSecond();
        double refillRate = (double) config.getRate() / config.getWindow().getSeconds();

        return redis.tokenBucketAllow(
                key, n, config.getBurst(), refillRate, now,
                (int) config.getWindow().getSeconds() * 2
        );
    }

    /** In-memory path — uses Storage.get/set with retry loop. */
    private boolean allowNMemory(String key, int n) {
        Instant now = Instant.now();
        double refillRate = (double) config.getRate() / config.getWindow().getSeconds();
        Duration ttl = config.getWindow().multipliedBy(2);

        while (true) { // CAS retry loop — same pattern as Go's for{} loop
            Object data = storage.get(key);
            Bucket bucket;

            if (data == null) {
                bucket = new Bucket(config.getBurst(), now, config.getBurst(), refillRate);
            } else {
                Bucket existing = (Bucket) data;
                bucket = existing.copy();

                // Refill tokens based on elapsed time
                double elapsed = Duration.between(bucket.lastRefillTime, now).toMillis() / 1000.0;
                double tokensAdded = elapsed * bucket.refillRate;
                bucket.tokens = Math.min(bucket.tokens + tokensAdded, bucket.capacity);
                bucket.lastRefillTime = now;
            }

            if (bucket.tokens >= n) {
                bucket.tokens -= n;
                storage.set(key, bucket, ttl);
                return true;
            } else {
                storage.set(key, bucket, ttl);
                return false;
            }
        }
    }

    @Override
    public void reset(String key) {
        storage.delete(key);
    }

    @Override
    public RateLimitStats getStats(String key) {
        Instant now = Instant.now();
        Object data = storage.get(key);

        if (data == null) {
            return new RateLimitStats(
                    config.getBurst(),
                    config.getBurst(),
                    now.plus(config.getWindow())
            );
        }

        Bucket bucket = (Bucket) data;
        double elapsed = Duration.between(bucket.lastRefillTime, now).toMillis() / 1000.0;
        double tokensAdded = elapsed * bucket.refillRate;
        double currentTokens = Math.min(bucket.tokens + tokensAdded, bucket.capacity);

        return new RateLimitStats(
                config.getBurst(),
                (int) currentTokens,
                bucket.lastRefillTime.plus(config.getWindow())
        );
    }
}
