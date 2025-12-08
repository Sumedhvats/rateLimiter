// Thread-safe in-memory storage using ConcurrentHashMap — equivalent to Go's MemoryStorage with sync.Map.
package com.sumedh.ratelimiter.storage;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * In-process, lock-free storage using ConcurrentHashMap + AtomicReference.
 * <p>
 * Uses a Compare-And-Swap (CAS) loop for the {@link #increment} method —
 * the same pattern as Go's sync.Map + CompareAndSwap in the original project.
 * A background daemon thread cleans up expired entries every 60 seconds.
 */
public class MemoryStorage implements Storage {

    /** Wrapper that stores a value alongside its expiry time. */
    private static class Entry {
        final Object value;
        final Instant expiresAt;

        Entry(Object value, Instant expiresAt) {
            this.value = value;
            this.expiresAt = expiresAt;
        }
    }

    private final ConcurrentHashMap<String, AtomicReference<Entry>> data = new ConcurrentHashMap<>();
    private final ScheduledExecutorService cleaner;

    public MemoryStorage() {
        // Daemon thread cleans expired keys every 60s — mirrors Go's time.Ticker cleanup
        cleaner = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "rate-limiter-cleanup");
            t.setDaemon(true); // won't prevent JVM shutdown
            return t;
        });
        cleaner.scheduleAtFixedRate(this::cleanupExpired, 60, 60, TimeUnit.SECONDS);
    }

    private void cleanupExpired() {
        Instant now = Instant.now();
        data.forEach((key, ref) -> {
            Entry entry = ref.get();
            if (entry != null && now.isAfter(entry.expiresAt)) {
                data.remove(key, ref);
            }
        });
    }

    @Override
    public Object get(String key) {
        AtomicReference<Entry> ref = data.get(key);
        if (ref == null) return null;
        Entry entry = ref.get();
        if (entry == null) return null;
        if (Instant.now().isAfter(entry.expiresAt)) {
            data.remove(key, ref);
            return null;
        }
        return entry.value;
    }

    @Override
    public void set(String key, Object value, Duration ttl) {
        Entry entry = new Entry(value, Instant.now().plus(ttl));
        data.compute(key, (k, existing) -> {
            if (existing == null) {
                return new AtomicReference<>(entry);
            }
            existing.set(entry);
            return existing;
        });
    }

    /**
     * Lock-free atomic increment using a CAS loop.
     * This is the Java equivalent of Go's sync.Map + CompareAndSwap pattern
     * used in the original MemoryStorage.Increment().
     */
    @Override
    public long increment(String key, int amount, Duration ttl) {
        while (true) {
            AtomicReference<Entry> ref = data.get(key);

            // Key doesn't exist yet — create it
            if (ref == null) {
                Entry newEntry = new Entry((long) amount, Instant.now().plus(ttl));
                AtomicReference<Entry> newRef = new AtomicReference<>(newEntry);
                AtomicReference<Entry> existing = data.putIfAbsent(key, newRef);
                if (existing == null) {
                    return amount; // We won the race
                }
                ref = existing; // Someone else created it first — fall through
            }

            Entry current = ref.get();

            // Expired — reset to fresh counter
            if (current == null || Instant.now().isAfter(current.expiresAt)) {
                Entry newEntry = new Entry((long) amount, Instant.now().plus(ttl));
                if (ref.compareAndSet(current, newEntry)) {
                    return amount;
                }
                continue; // CAS failed, retry
            }

            // Normal increment
            long currentValue = (long) current.value;
            long newValue = currentValue + amount;
            Entry newEntry = new Entry(newValue, current.expiresAt);
            if (ref.compareAndSet(current, newEntry)) {
                return newValue;
            }
            // CAS failed → another thread modified it, retry
        }
    }

    @Override
    public void delete(String key) {
        data.remove(key);
    }

    /** Shut down the background cleanup thread. */
    public void shutdown() {
        cleaner.shutdownNow();
    }
}
