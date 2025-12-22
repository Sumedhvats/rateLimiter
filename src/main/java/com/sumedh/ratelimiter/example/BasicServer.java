// Example HTTP server with rate limiting — equivalent to Go's examples/basic_server/main.go.
package com.sumedh.ratelimiter.example;

import com.sumedh.ratelimiter.limiter.RateLimiterConfig;
import com.sumedh.ratelimiter.limiter.SlidingWindowLimiter;
import com.sumedh.ratelimiter.middleware.RateLimitHandler;
import com.sumedh.ratelimiter.storage.MemoryStorage;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

/**
 * Minimal HTTP server that demonstrates the rate-limiting library.
 * <p>
 * Uses JDK's built-in {@link com.sun.net.httpserver.HttpServer} — no Spring Boot,
 * no external web framework. Run this class and hit:
 * <pre>
 *   curl http://localhost:8080/api/data
 * </pre>
 */
public class BasicServer {

    public static void main(String[] args) throws IOException {
        // 1. Create in-memory storage
        MemoryStorage store = new MemoryStorage();

        // 2. Configure: 10 requests per minute (same as Go example)
        RateLimiterConfig config = new RateLimiterConfig(10, Duration.ofMinutes(1));

        // 3. Create sliding-window limiter
        SlidingWindowLimiter limiter = new SlidingWindowLimiter(store, config);

        // 4. Create HTTP server (JDK built-in, no Spring needed)
        HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0);

        // 5. Wrap the API handler with rate-limiting middleware
        server.createContext("/api/data", new RateLimitHandler(
                BasicServer::apiHandler,
                limiter
        ));

        server.setExecutor(null); // Uses default JDK thread pool
        server.start();

        System.out.println("Server starting on :8080");
        System.out.println("Try: curl http://localhost:8080/api/data");
    }

    /** Simple JSON handler — mirrors Go's mux.HandleFunc("/api/data", ...) */
    private static void apiHandler(HttpExchange exchange) throws IOException {
        String json = String.format(
                "{\"message\":\"Hello from rate-limited API!\",\"time\":\"%s\"}",
                Instant.now().toString()
        );

        exchange.getResponseHeaders().set("Content-Type", "application/json");
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(body);
        }
    }
}
