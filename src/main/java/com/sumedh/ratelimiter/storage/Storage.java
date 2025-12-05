// Storage abstraction — equivalent to Go's Storage interface (pluggable backend).
package com.sumedh.ratelimiter.storage;

import java.time.Duration;

/**
 * Backend contract for persisting rate-limit counters.
 * Implementations: {@link MemoryStorage} (in-process) and {@link RedisStorage} (distributed).
 */
public interface Storage {

    /**
     * Retrieve a value by key. Returns {@code null} if the key does not exist or has expired.
     */
    Object get(String key);

    /**
     * Store a value with a TTL. Overwrites any existing value for the key.
     */
    void set(String key, Object value, Duration ttl);

    /**
     * Atomically increment a key's counter by {@code amount} and return the new value.
     * If the key does not exist, it is created with the given TTL.
     */
    long increment(String key, int amount, Duration ttl);

    /**
     * Delete a key from the store.
     */
    void delete(String key);
}
