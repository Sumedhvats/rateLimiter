// JMH benchmarks — equivalent to Go's benchmarks/concurrent_benchmark_test.go.
package com.sumedh.ratelimiter.benchmark;

import com.sumedh.ratelimiter.limiter.*;
import com.sumedh.ratelimiter.storage.MemoryStorage;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.runner.Runner;
import org.openjdk.jmh.runner.options.Options;
import org.openjdk.jmh.runner.options.OptionsBuilder;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * JMH micro-benchmarks for all 4 rate-limiting algorithms.
 * <p>
 * JMH is the Java equivalent of Go's {@code testing.B}.
 * It handles warmup iterations, fork isolation, and statistical reporting.
 *
 * <h3>How to run:</h3>
 * <pre>
 *   mvn clean package
 *   java -jar target/rate-limiter-java-1.0.0.jar
 * </pre>
 *
 * <h3>Key JMH annotations explained:</h3>
 * <ul>
 *   <li>{@code @BenchmarkMode(Mode.AverageTime)} — reports avg time per operation (like Go's ns/op)</li>
 *   <li>{@code @OutputTimeUnit(TimeUnit.NANOSECONDS)} — output in nanoseconds</li>
 *   <li>{@code @Warmup(iterations=3)} — 3 warmup rounds before measuring (JIT compilation)</li>
 *   <li>{@code @Measurement(iterations=5)} — 5 actual measurement rounds</li>
 *   <li>{@code @Fork(1)} — run in 1 separate JVM fork</li>
 *   <li>{@code @State(Scope.Benchmark)} — shared state across all threads in one benchmark</li>
 *   <li>{@code @Threads} — number of concurrent threads (like Go's b.RunParallel)</li>
 * </ul>
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
@State(Scope.Benchmark)
public class RateLimiterBenchmark {

    private static final int KEY_POOL_SIZE = 1000;

    private MemoryStorage store;
    private TokenBucketLimiter tokenBucket;
    private FixedWindowLimiter fixedWindow;
    private SlidingWindowLimiter slidingWindow;
    private LeakyBucketLimiter leakyBucket;
    private String[] keys;
    private final AtomicLong counter = new AtomicLong(0);

    @Setup(Level.Trial)
    public void setup() {
        store = new MemoryStorage();
        RateLimiterConfig config = new RateLimiterConfig(100, Duration.ofSeconds(1));

        tokenBucket = new TokenBucketLimiter(store, config);
        fixedWindow = new FixedWindowLimiter(store, config);
        slidingWindow = new SlidingWindowLimiter(store, config);
        leakyBucket = new LeakyBucketLimiter(store, config);

        keys = new String[KEY_POOL_SIZE];
        for (int i = 0; i < KEY_POOL_SIZE; i++) {
            keys[i] = "user-" + i;
        }
    }

    @TearDown(Level.Trial)
    public void teardown() {
        store.shutdown();
    }

    // ── Single Key — Sequential ──────────────────────────────────────────

    @Benchmark
    @Threads(1)
    public boolean tokenBucket_singleKey_sequential() {
        return tokenBucket.allow("user1");
    }

    @Benchmark
    @Threads(1)
    public boolean fixedWindow_singleKey_sequential() {
        return fixedWindow.allow("user1");
    }

    @Benchmark
    @Threads(1)
    public boolean slidingWindow_singleKey_sequential() {
        return slidingWindow.allow("user1");
    }

    @Benchmark
    @Threads(1)
    public boolean leakyBucket_singleKey_sequential() {
        return leakyBucket.allow("user1");
    }

    // ── Single Key — Concurrent (like Go's b.RunParallel) ────────────────

    @Benchmark
    @Threads(8)
    public boolean tokenBucket_singleKey_concurrent() {
        return tokenBucket.allow("user1");
    }

    @Benchmark
    @Threads(8)
    public boolean fixedWindow_singleKey_concurrent() {
        return fixedWindow.allow("user1");
    }

    @Benchmark
    @Threads(8)
    public boolean slidingWindow_singleKey_concurrent() {
        return slidingWindow.allow("user1");
    }

    @Benchmark
    @Threads(8)
    public boolean leakyBucket_singleKey_concurrent() {
        return leakyBucket.allow("user1");
    }

    // ── Multiple Keys — Concurrent (realistic load) ─────────────────────

    @Benchmark
    @Threads(8)
    public boolean tokenBucket_multiKey_concurrent() {
        long idx = counter.incrementAndGet();
        return tokenBucket.allow(keys[(int) (idx % KEY_POOL_SIZE)]);
    }

    @Benchmark
    @Threads(8)
    public boolean fixedWindow_multiKey_concurrent() {
        long idx = counter.incrementAndGet();
        return fixedWindow.allow(keys[(int) (idx % KEY_POOL_SIZE)]);
    }

    @Benchmark
    @Threads(8)
    public boolean slidingWindow_multiKey_concurrent() {
        long idx = counter.incrementAndGet();
        return slidingWindow.allow(keys[(int) (idx % KEY_POOL_SIZE)]);
    }

    @Benchmark
    @Threads(8)
    public boolean leakyBucket_multiKey_concurrent() {
        long idx = counter.incrementAndGet();
        return leakyBucket.allow(keys[(int) (idx % KEY_POOL_SIZE)]);
    }

    /** Main method so you can run benchmarks directly with: java -jar target/*.jar */
    public static void main(String[] args) throws Exception {
        Options opt = new OptionsBuilder()
                .include(RateLimiterBenchmark.class.getSimpleName())
                .forks(1)
                .build();
        new Runner(opt).run();
    }
}
