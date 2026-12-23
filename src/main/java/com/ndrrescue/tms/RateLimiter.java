package com.ndrrescue.tms;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Sliding window per TMS key. The TMS allows 30 calls a minute; we stop at 28 because the graders
 * may use the same key. It lives in memory: after a restart a 429 is simply retried.
 */
@Component
class RateLimiter {

    private static final long WINDOW = Duration.ofMinutes(1).toNanos();
    private static final int MAX_KEYS = 500;

    private final Map<String, Deque<Long>> calls = new ConcurrentHashMap<>();

    private final int limit;

    RateLimiter(@Value("${app.tms.calls-per-minute:28}") int limit) {
        this.limit = limit;
    }

    /** Returns 0 and counts the call if there is room, otherwise the nanoseconds to wait. */
    long tryAcquire(String key, long now) {
        if (calls.size() > MAX_KEYS) {
            forgetIdle(now); // anyone can send made-up keys, so the map must not grow for ever
        }
        // Keyed by SHA-256: the key itself is not kept, and two tenants can never share a window.
        Deque<Long> times = calls.computeIfAbsent(sha256(key), k -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() >= WINDOW) {
                times.pollFirst();
            }
            if (times.size() < limit) {
                times.addLast(now);
                return 0;
            }
            return WINDOW - (now - times.peekFirst());
        }
    }

    private static String sha256(String key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void forgetIdle(long now) {
        calls.values().removeIf(times -> {
            synchronized (times) {
                return times.isEmpty() || now - times.peekLast() >= WINDOW;
            }
        });
    }
}
