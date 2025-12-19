// Leaky Bucket algorithm — requests drain at a fixed rate, smoothing traffic.
package com.sumedh.ratelimiter.limiter;

import com.sumedh.ratelimiter.storage.RedisStorage;
import com.sumedh.ratelimiter.storage.Storage;

import java.time.Duration;
import java.time.Instant;

/**
 * Leaky Bucket rate limiter (new in Java version, 4th algorithm).
 * <p>
 * Conceptually a bucket with a fixed outflow rate:
 * <ul>
 *   <li>Each request adds 1 unit of "water" to the bucket.</li>
 *   <li>Water leaks out at a constant rate ({@code rate / window}).</li>
 *   <li>If the bucket overflows (water > capacity), the request is denied.</li>
 * </ul>
 * Unlike Token Bucket (which fills up), Leaky Bucket drains — producing a smooth,
 * fixed-rate output even under bursty input.
 */
public class LeakyBucketLimiter implements RateLimiter {

    /** Bucket state stored in memory per key. */
    private static class Bucket {
        double waterLevel;
        Instant lastLeakTime;

        Bucket(double waterLevel, Instant lastLeakTime) {
            this.waterLevel = waterLevel;
            this.lastLeakTime = lastLeakTime;
        }

        Bucket copy() {
            return new Bucket(waterLevel, lastLeakTime);
        }
    }

    private final Storage storage;
    private final RateLimiterConfig config;

    public LeakyBucketLimiter(Storage storage, RateLimiterConfig config) {
        this.storage = storage;
        this.config = config;
    }

    @Override
    public boolean allow(String key) {
        return allowN(key, 1);
    }

    @Override
    public boolean allowN(String key, int n) {
        if (storage instanceof RedisStorage redisStorage) {
            return allowNRedis(redisStorage, key, n);
        }
        return allowNMemory(key, n);
    }

    private boolean allowNRedis(RedisStorage redis, String key, int n) {
        long now = Instant.now().getEpochSecond();
        double leakRate = (double) config.getRate() / config.getWindow().getSeconds();
        // Leaky bucket: capacity = burst (or rate if burst not set)
        int capacity = config.getBurst();

        // For each request in n, we call the Lua script once
        // (Lua script handles single-request increments)
        for (int i = 0; i < n; i++) {
            boolean allowed = redis.leakyBucketAllow(
                    key, capacity, leakRate, now,
                    (int) config.getWindow().getSeconds() * 2
            );
            if (!allowed) return false;
        }
        return true;
    }

    private boolean allowNMemory(String key, int n) {
        Instant now = Instant.now();
        double leakRate = (double) config.getRate() / config.getWindow().getSeconds();
        int capacity = config.getBurst();
        Duration ttl = config.getWindow().multipliedBy(2);

        Object data = storage.get(key);
        Bucket bucket;

        if (data == null) {
            bucket = new Bucket(0, now);
        } else {
            Bucket existing = (Bucket) data;
            bucket = existing.copy();

            // Drain water based on elapsed time
            double elapsed = Duration.between(bucket.lastLeakTime, now).toMillis() / 1000.0;
            double leaked = elapsed * leakRate;
            bucket.waterLevel = Math.max(bucket.waterLevel - leaked, 0);
            bucket.lastLeakTime = now;
        }

        // Try to add n units of water
        if (bucket.waterLevel + n <= capacity) {
            bucket.waterLevel += n;
            storage.set(key, bucket, ttl);
            return true;
        } else {
            storage.set(key, bucket, ttl);
            return false;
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
        int capacity = config.getBurst();

        if (data == null) {
            return new RateLimitStats(capacity, capacity, now.plus(config.getWindow()));
        }

        Bucket bucket = (Bucket) data;
        double elapsed = Duration.between(bucket.lastLeakTime, now).toMillis() / 1000.0;
        double leakRate = (double) config.getRate() / config.getWindow().getSeconds();
        double leaked = elapsed * leakRate;
        double currentLevel = Math.max(bucket.waterLevel - leaked, 0);

        int remaining = Math.max(0, (int) (capacity - currentLevel));
        return new RateLimitStats(capacity, remaining, bucket.lastLeakTime.plus(config.getWindow()));
    }
}
