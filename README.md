# rate-limiter-java

**A production-ready, high-performance rate limiting library for Java with 4 algorithms and pluggable storage backends.**

[![Java 17+](https://img.shields.io/badge/Java-17%2B-blue.svg)](https://openjdk.org/)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](https://opensource.org/licenses/MIT)

---

## Why This Library?

Most Java rate limiters lock you into a single algorithm or require Spring Boot. This library provides:

- **4 battle-tested algorithms** — Token Bucket, Fixed Window, Sliding Window, Leaky Bucket
- **Pluggable storage** — In-memory (ConcurrentHashMap + CAS) or Redis (Jedis + Lua scripts)
- **Atomic Redis operations** — Lua scripts ensure consistency under high concurrency
- **Pure Core Java** — No Spring Boot needed, uses JDK's built-in HttpServer for middleware
- **JMH benchmarks** — Rigorous micro-benchmarking suite

---

## Quick Start

```java
import com.sumedh.ratelimiter.limiter.*;
import com.sumedh.ratelimiter.storage.MemoryStorage;
import java.time.Duration;

public class Main {
    public static void main(String[] args) {
        MemoryStorage store = new MemoryStorage();

        // 10 requests per minute
        RateLimiterConfig config = new RateLimiterConfig(10, Duration.ofMinutes(1));
        SlidingWindowLimiter limiter = new SlidingWindowLimiter(store, config);

        boolean allowed = limiter.allow("user:alice");
        System.out.println(allowed ? "Request allowed!" : "Rate limit exceeded!");
    }
}
```

---

## Algorithms

| Algorithm | Best For | Key Trade-off |
|-----------|----------|---------------|
| **Token Bucket** | API gateways, burst handling | Smooth traffic + burst support |
| **Fixed Window** | Simple counting, analytics | Fast but has boundary-burst issue |
| **Sliding Window** | General-purpose (recommended) | Best accuracy-performance balance |
| **Leaky Bucket** | Traffic shaping, queue-based | Smoothest output, no bursts |

---

## Architecture

```
rate-limiter-java/
├── pom.xml                              # Maven build + JMH/Jedis/JUnit deps
├── src/main/java/com/sumedh/ratelimiter/
│   ├── limiter/
│   │   ├── RateLimiter.java             # Core interface (4 methods)
│   │   ├── RateLimiterConfig.java       # Config POJO (rate, window, burst)
│   │   ├── RateLimitStats.java          # Stats DTO for HTTP headers
│   │   ├── TokenBucketLimiter.java      # Token bucket with refill logic
│   │   ├── FixedWindowLimiter.java      # Fixed time-window counter
│   │   ├── SlidingWindowLimiter.java    # Weighted sliding window
│   │   └── LeakyBucketLimiter.java      # Queue-based drain limiter
│   ├── storage/
│   │   ├── Storage.java                 # Storage interface (pluggable)
│   │   ├── MemoryStorage.java           # ConcurrentHashMap + CAS loop
│   │   └── RedisStorage.java            # Jedis + 4 Lua scripts
│   ├── middleware/
│   │   └── RateLimitHandler.java        # JDK HttpServer middleware
│   └── example/
│       └── BasicServer.java             # Runnable demo server
└── src/test/java/com/sumedh/ratelimiter/
    ├── limiter/
    │   ├── TokenBucketLimiterTest.java   # Token bucket unit tests
    │   └── WindowLimiterTest.java        # Window + leaky bucket tests
    ├── storage/
    │   └── MemoryStorageTest.java        # CAS atomicity tests
    └── benchmark/
        └── RateLimiterBenchmark.java     # JMH benchmarks (all 4 algos)
```

---

## Storage Backends

### In-Memory (Single Instance)
```java
MemoryStorage store = new MemoryStorage();
// Thread-safe via ConcurrentHashMap + AtomicReference CAS loop
// Background daemon cleans expired entries every 60s
```

### Redis (Distributed)
```java
RedisStorage store = new RedisStorage("localhost", 6379);
// Connection pooling via JedisPool
// All rate-limit ops are atomic Lua scripts (no race conditions)
```

---

## HTTP Middleware

Uses JDK's built-in `com.sun.net.httpserver` — no Spring Boot needed:

```java
HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0);
server.createContext("/api/data", new RateLimitHandler(myHandler, limiter));
server.start();
```

Auto-sets headers: `X-RateLimit-Limit`, `X-RateLimit-Remaining`, `X-RateLimit-Reset`

---

## Running

```bash
# Run tests
mvn test

# Build + run benchmarks
mvn clean package
java -jar target/rate-limiter-java-1.0.0.jar

# Run example server
mvn compile exec:java -Dexec.mainClass="com.sumedh.ratelimiter.example.BasicServer"
```

---

## Key Design Decisions

- **CAS loop over synchronized** — Lock-free `AtomicReference.compareAndSet()` in MemoryStorage avoids lock contention
- **Lua scripts via `jedis.eval()`** — Atomic multi-step operations on Redis, no distributed locks needed
- **Strategy pattern** — All 4 algorithms implement `RateLimiter` interface, swappable at runtime
- **JDK HttpServer** — Zero external web framework dependencies

---

## License

MIT
