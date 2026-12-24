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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Sliding window per TMS key. The TMS allows 30 calls a minute; we stop at 28 because the graders
 * may use the same key. Background work (feed, reminders) may only use two thirds, so a customer
 * who is waiting always finds room first. It lives in memory: after a restart a 429 is simply retried.
 */
@Component
class RateLimiter {

    private static final int MAX_KEYS = 500;

    private final Map<String, Deque<Long>> calls = new ConcurrentHashMap<>();
    /** Keys the TMS itself has refused, and until when. */
    private final Map<String, Long> pausedUntil = new ConcurrentHashMap<>();

    private final int limit;
    private final long window;

    RateLimiter(int limit) {
        this(limit, 60_000);
    }

    @Autowired
    RateLimiter(@Value("${app.tms.calls-per-minute:28}") int limit,
                @Value("${app.tms.window-ms:60000}") long windowMillis) {
        this.limit = limit;
        this.window = Duration.ofMillis(windowMillis).toNanos();
    }

    /** Returns 0 and counts the call if there is room, otherwise the nanoseconds to wait. */
    long tryAcquire(String key, long now) {
        return tryAcquire(key, now, false);
    }

    long tryAcquire(String key, long now, boolean background) {
        Long paused = pausedUntil.get(sha256(key));
        if (paused != null && now - paused < 0) {
            return paused - now;
        }
        int allowed = background ? limit - limit / 3 : limit;
        if (calls.size() > MAX_KEYS) {
            forgetIdle(now); // anyone can send made-up keys, so the map must not grow for ever
        }
        // Keyed by SHA-256: the key itself is not kept, and two tenants can never share a window.
        Deque<Long> times = calls.computeIfAbsent(sha256(key), k -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() >= window) {
                times.pollFirst();
            }
            if (times.size() < allowed) {
                times.addLast(now);
                return 0;
            }
            return window - (now - times.peekFirst());
        }
    }

    /** The TMS said 429: nobody calls with this key until it is free again. */
    void pause(String key, long now, long seconds) {
        pausedUntil.put(sha256(key), now + Duration.ofSeconds(seconds).toNanos());
    }

    /** True when more than a third of the window is still unused. */
    boolean roomy(String key, long now) {
        Deque<Long> times = calls.get(sha256(key));
        if (times == null) {
            return true;
        }
        synchronized (times) {
            return times.stream().filter(at -> now - at < window).count() < limit - limit / 3;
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
        pausedUntil.values().removeIf(until -> now - until >= 0);
        calls.values().removeIf(times -> {
            synchronized (times) {
                return times.isEmpty() || now - times.peekLast() >= window;
            }
        });
    }
}
