// HTTP middleware that wraps any HttpHandler with rate limiting — equivalent to Go's RateLimitMiddleware.
package com.sumedh.ratelimiter.middleware;

import com.sumedh.ratelimiter.limiter.RateLimiter;
import com.sumedh.ratelimiter.limiter.RateLimitStats;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

/**
 * Rate-limiting HTTP middleware for JDK's built-in HttpServer.
 * <p>
 * This is the Java equivalent of Go's {@code middleware.RateLimitMiddleware()}.
 * It wraps any {@link HttpHandler} and intercepts requests to enforce rate limits.
 * <p>
 * No Spring Boot needed — uses the JDK's {@code com.sun.net.httpserver} API,
 * which is part of standard Java since JDK 6.
 *
 * <h3>Usage:</h3>
 * <pre>
 *   HttpHandler myHandler = exchange -> { ... };
 *   HttpHandler rateLimited = new RateLimitHandler(myHandler, limiter);
 *   server.createContext("/api", rateLimited);
 * </pre>
 */
public class RateLimitHandler implements HttpHandler {

    private final HttpHandler next;
    private final RateLimiter limiter;
    private final Function<HttpExchange, String> keyExtractor;

    /**
     * @param next         the handler to delegate to if the request is allowed
     * @param limiter      any RateLimiter implementation
     * @param keyExtractor function to extract a unique client key (e.g. IP) from the request
     */
    public RateLimitHandler(HttpHandler next, RateLimiter limiter,
                            Function<HttpExchange, String> keyExtractor) {
        this.next = next;
        this.limiter = limiter;
        this.keyExtractor = keyExtractor;
    }

    /** Convenience constructor — defaults to IP-based key extraction. */
    public RateLimitHandler(HttpHandler next, RateLimiter limiter) {
        this(next, limiter, RateLimitHandler::defaultKeyExtractor);
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        String key = keyExtractor.apply(exchange);

        if (key == null || key.isEmpty()) {
            sendError(exchange, 400, "{\"error\":\"Unable to determine client IP\"}");
            return;
        }

        boolean allowed = limiter.allow(key);

        if (!allowed) {
            sendError(exchange, 429,
                    "{\"error\":\"Rate limit exceeded. Try again later.\"}");
            return;
        }

        // Set rate-limit headers (same as Go middleware)
        RateLimitStats stats = limiter.getStats(key);
        if (stats != null) {
            exchange.getResponseHeaders().set("X-RateLimit-Limit",
                    String.valueOf(stats.getLimit()));
            exchange.getResponseHeaders().set("X-RateLimit-Remaining",
                    String.valueOf(stats.getRemaining()));
            exchange.getResponseHeaders().set("X-RateLimit-Reset",
                    String.valueOf(stats.getResetAt().getEpochSecond()));
        }

        // Delegate to the next handler
        next.handle(exchange);
    }

    /**
     * Default key extractor — checks X-Forwarded-For header first,
     * then falls back to the remote address.
     * Same logic as Go's DefaultKeyFunc.
     */
    public static String defaultKeyExtractor(HttpExchange exchange) {
        // Check X-Forwarded-For header (for reverse proxy setups)
        String xff = exchange.getRequestHeaders().getFirst("X-Forwarded-For");
        if (xff != null && !xff.isEmpty()) {
            // Take the first IP in the comma-separated list
            String firstIp = xff.split(",")[0].trim();
            if (!firstIp.isEmpty()) {
                return firstIp;
            }
        }

        // Fall back to remote address
        InetSocketAddress remote = exchange.getRemoteAddress();
        if (remote != null && remote.getAddress() != null) {
            return remote.getAddress().getHostAddress();
        }

        return "";
    }

    private void sendError(HttpExchange exchange, int statusCode, String body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(statusCode, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
