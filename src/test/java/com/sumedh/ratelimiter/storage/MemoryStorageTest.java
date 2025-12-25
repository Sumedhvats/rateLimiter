// Unit tests for MemoryStorage — tests CAS atomicity and TTL expiry.
package com.sumedh.ratelimiter.storage;

import org.junit.jupiter.api.*;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class MemoryStorageTest {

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
    @DisplayName("Get returns null for nonexistent key")
    void getReturnsNull() {
        assertNull(store.get("missing-key"));
    }

    @Test
    @DisplayName("Set and Get round-trip")
    void setAndGet() {
        store.set("key1", "value1", Duration.ofMinutes(1));
        assertEquals("value1", store.get("key1"));
    }

    @Test
    @DisplayName("Entries expire after TTL")
    void expiresAfterTtl() throws InterruptedException {
        store.set("key1", "value1", Duration.ofMillis(100));
        assertNotNull(store.get("key1"));

        Thread.sleep(150);
        assertNull(store.get("key1"), "Should be expired after TTL");
    }

    @Test
    @DisplayName("Increment creates key if missing")
    void incrementCreatesKey() {
        long result = store.increment("counter", 5, Duration.ofMinutes(1));
        assertEquals(5, result);
    }

    @Test
    @DisplayName("Increment adds to existing value")
    void incrementAdds() {
        store.increment("counter", 3, Duration.ofMinutes(1));
        long result = store.increment("counter", 7, Duration.ofMinutes(1));
        assertEquals(10, result);
    }

    @Test
    @DisplayName("Delete removes key")
    void deleteRemovesKey() {
        store.set("key1", "value1", Duration.ofMinutes(1));
        store.delete("key1");
        assertNull(store.get("key1"));
    }

    @Test
    @DisplayName("Concurrent increments are atomic (no lost updates)")
    void concurrentIncrementsAtomic() throws InterruptedException {
        int threads = 8;
        int incrementsPerThread = 1000;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(threads);
        AtomicLong expectedTotal = new AtomicLong(0);

        for (int t = 0; t < threads; t++) {
            executor.submit(() -> {
                for (int i = 0; i < incrementsPerThread; i++) {
                    store.increment("counter", 1, Duration.ofMinutes(1));
                }
                expectedTotal.addAndGet(incrementsPerThread);
                latch.countDown();
            });
        }

        latch.await();
        executor.shutdown();

        long actual = (long) store.get("counter");
        assertEquals(threads * incrementsPerThread, actual,
                "All increments should be counted — CAS ensures no lost updates");
    }
}
