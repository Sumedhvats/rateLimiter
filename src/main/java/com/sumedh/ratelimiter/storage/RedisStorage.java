// Redis storage backend using Jedis + Lua scripts — equivalent to Go's RedisMemory with go-redis.
package com.sumedh.ratelimiter.storage;

import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import java.time.Duration;
import java.util.Collections;
import java.util.List;

/**
 * Distributed storage backed by Redis (Jedis client).
 * <p>
 * All multi-step rate-limit operations (token-bucket, sliding-window, fixed-window)
 * are implemented as Lua scripts executed via {@code jedis.eval()}.
 * Lua scripts run atomically on the Redis server — no race conditions,
 * no distributed locks, same approach as the Go project's redis.NewScript().
 */
public class RedisStorage implements Storage {

    private final JedisPool pool;

    // ── Lua scripts (embedded as Java strings — same as Go's redis.NewScript) ────

    /** Token Bucket: refill tokens based on elapsed time, then try to consume. */
    private static final String TOKEN_BUCKET_LUA =
            """
            local key = KEYS[1]
            local tokens_to_consume = tonumber(ARGV[1])
            local capacity = tonumber(ARGV[2])
            local refill_rate = tonumber(ARGV[3])
            local now = tonumber(ARGV[4])
            local ttl = tonumber(ARGV[5])
            
            local bucket = redis.call('GET', key)
            local current_tokens
            local last_refill
            
            if bucket == false then
                current_tokens = capacity
                last_refill = now
            else
                local colon_pos = string.find(bucket, ":")
                current_tokens = tonumber(string.sub(bucket, 1, colon_pos - 1))
                last_refill = tonumber(string.sub(bucket, colon_pos + 1))
            end
            
            local elapsed = now - last_refill
            local tokens_to_add = elapsed * refill_rate
            current_tokens = math.min(current_tokens + tokens_to_add, capacity)
            
            if current_tokens >= tokens_to_consume then
                current_tokens = current_tokens - tokens_to_consume
                local new_bucket = string.format("%.6f:%d", current_tokens, now)
                redis.call('SETEX', key, ttl, new_bucket)
                return 1
            else
                local new_bucket = string.format("%.6f:%d", current_tokens, now)
                redis.call('SETEX', key, ttl, new_bucket)
                return 0
            end
            """;

    /** Fixed Window: atomic check-and-increment in a single Lua call. */
    private static final String FIXED_WINDOW_LUA =
            """
            local key = KEYS[1]
            local increment = tonumber(ARGV[1])
            local limit = tonumber(ARGV[2])
            local ttl = tonumber(ARGV[3])
            
            local current = tonumber(redis.call('GET', key) or '0')
            if current + increment > limit then
                return 0
            end
            
            redis.call('INCRBY', key, increment)
            redis.call('EXPIRE', key, ttl)
            return 1
            """;

    /** Sliding Window: weighted count from current + previous window. */
    private static final String SLIDING_WINDOW_LUA =
            """
            local current_key = KEYS[1]
            local previous_key = KEYS[2]
            local limit = tonumber(ARGV[1])
            local weight = tonumber(ARGV[2])
            local ttl = tonumber(ARGV[3])
            local increment = tonumber(ARGV[4])
            
            local current = tonumber(redis.call('GET', current_key) or '0')
            local previous = tonumber(redis.call('GET', previous_key) or '0')
            
            local weighted_count = math.floor(previous * weight) + current
            if weighted_count + increment > limit then
                return 0
            end
            
            redis.call('INCRBY', current_key, increment)
            redis.call('EXPIRE', current_key, ttl)
            return 1
            """;

    /** Leaky Bucket: queue-based, drains at a fixed rate. */
    private static final String LEAKY_BUCKET_LUA =
            """
            local key = KEYS[1]
            local capacity = tonumber(ARGV[1])
            local leak_rate = tonumber(ARGV[2])
            local now = tonumber(ARGV[3])
            local ttl = tonumber(ARGV[4])
            
            local bucket = redis.call('GET', key)
            local water_level
            local last_leak
            
            if bucket == false then
                water_level = 0
                last_leak = now
            else
                local colon_pos = string.find(bucket, ":")
                water_level = tonumber(string.sub(bucket, 1, colon_pos - 1))
                last_leak = tonumber(string.sub(bucket, colon_pos + 1))
            end
            
            local elapsed = now - last_leak
            local leaked = elapsed * leak_rate
            water_level = math.max(water_level - leaked, 0)
            
            if water_level + 1 <= capacity then
                water_level = water_level + 1
                local new_bucket = string.format("%.6f:%d", water_level, now)
                redis.call('SETEX', key, ttl, new_bucket)
                return 1
            else
                local new_bucket = string.format("%.6f:%d", water_level, now)
                redis.call('SETEX', key, ttl, new_bucket)
                return 0
            end
            """;

    /**
     * Create a RedisStorage backed by a connection pool.
     *
     * @param host Redis host (e.g. "localhost")
     * @param port Redis port (e.g. 6379)
     */
    public RedisStorage(String host, int port) {
        JedisPoolConfig poolConfig = new JedisPoolConfig();
        poolConfig.setMaxTotal(10);
        poolConfig.setMinIdle(5);
        this.pool = new JedisPool(poolConfig, host, port, 5000); // 5s timeout
    }

    /** Constructor that accepts an existing JedisPool (useful for tests). */
    public RedisStorage(JedisPool pool) {
        this.pool = pool;
    }

    // ── Storage interface methods ────────────────────────────────────────────

    @Override
    public Object get(String key) {
        try (Jedis jedis = pool.getResource()) {
            String val = jedis.get(key);
            if (val == null) return null;
            // Try parsing as long (mirrors Go's strconv.ParseInt)
            try {
                return Long.parseLong(val);
            } catch (NumberFormatException e) {
                return val;
            }
        }
    }

    @Override
    public void set(String key, Object value, Duration ttl) {
        try (Jedis jedis = pool.getResource()) {
            jedis.setex(key, ttl.getSeconds(), String.valueOf(value));
        }
    }

    @Override
    public long increment(String key, int amount, Duration ttl) {
        try (Jedis jedis = pool.getResource()) {
            long result = jedis.incrBy(key, amount);
            jedis.expire(key, ttl.getSeconds());
            return result;
        }
    }

    @Override
    public void delete(String key) {
        try (Jedis jedis = pool.getResource()) {
            jedis.del(key);
        }
    }

    // ── Lua-script helpers called directly by limiter algorithms ─────────────

    /**
     * Execute the Token Bucket Lua script atomically on Redis.
     * Same contract as Go's RedisMemory.TokenBucketAllow().
     */
    public boolean tokenBucketAllow(String key, int tokens, int capacity,
                                    double refillRate, long nowUnix, int ttl) {
        try (Jedis jedis = pool.getResource()) {
            Object result = jedis.eval(
                    TOKEN_BUCKET_LUA,
                    Collections.singletonList(key),
                    List.of(
                            String.valueOf(tokens),
                            String.valueOf(capacity),
                            String.valueOf(refillRate),
                            String.valueOf(nowUnix),
                            String.valueOf(ttl)
                    )
            );
            return ((Long) result) == 1;
        }
    }

    /**
     * Execute the Fixed Window Lua script atomically on Redis.
     * Same contract as Go's RedisMemory.FixedWindowIncrement().
     */
    public boolean fixedWindowIncrement(String key, int increment, int limit, int ttl) {
        try (Jedis jedis = pool.getResource()) {
            Object result = jedis.eval(
                    FIXED_WINDOW_LUA,
                    Collections.singletonList(key),
                    List.of(
                            String.valueOf(increment),
                            String.valueOf(limit),
                            String.valueOf(ttl)
                    )
            );
            return ((Long) result) == 1;
        }
    }

    /**
     * Execute the Sliding Window Lua script atomically on Redis.
     * Same contract as Go's RedisMemory.SlidingWindowIncrement().
     */
    public boolean slidingWindowIncrement(String currentKey, String previousKey,
                                          int limit, double weight, Duration ttl) {
        try (Jedis jedis = pool.getResource()) {
            Object result = jedis.eval(
                    SLIDING_WINDOW_LUA,
                    List.of(currentKey, previousKey),
                    List.of(
                            String.valueOf(limit),
                            String.valueOf(weight),
                            String.valueOf(ttl.getSeconds()),
                            "1"
                    )
            );
            return ((Long) result) == 1;
        }
    }

    /**
     * Execute the Leaky Bucket Lua script atomically on Redis.
     * (New algorithm added in Java version.)
     */
    public boolean leakyBucketAllow(String key, int capacity, double leakRate,
                                    long nowUnix, int ttl) {
        try (Jedis jedis = pool.getResource()) {
            Object result = jedis.eval(
                    LEAKY_BUCKET_LUA,
                    Collections.singletonList(key),
                    List.of(
                            String.valueOf(capacity),
                            String.valueOf(leakRate),
                            String.valueOf(nowUnix),
                            String.valueOf(ttl)
                    )
            );
            return ((Long) result) == 1;
        }
    }

    /** Close the connection pool. Call on application shutdown. */
    public void close() {
        pool.close();
    }
}
