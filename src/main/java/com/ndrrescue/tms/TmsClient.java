package com.ndrrescue.tms;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The only class that talks to the TMS. Every call is rate limited and retried until the deadline.
 * Retrying a write is safe because the caller passes the same Idempotency-Key and the same body.
 */
@Component
public class TmsClient {

    private static final int ATTEMPTS = 4;
    private static final Logger log = LoggerFactory.getLogger(TmsClient.class);

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3))
            .build();
    private final ObjectMapper json;
    private final RateLimiter limiter;
    private final String baseUrl;
    private final long backoffMillis;

    TmsClient(ObjectMapper json, RateLimiter limiter,
              @Value("${app.tms.base-url}") String baseUrl,
              @Value("${app.tms.backoff-ms}") long backoffMillis) {
        this.json = json;
        this.limiter = limiter;
        this.baseUrl = baseUrl;
        this.backoffMillis = backoffMillis;
    }

    /** The code of the exception for a write that was dropped before it was sent. */
    public static final String WITHDRAWN = "WITHDRAWN";

    private static final ThreadLocal<Boolean> BACKGROUND = ThreadLocal.withInitial(() -> false);

    /** Calls made by this work give way to customers. */
    public static void inBackground(Runnable work) {
        boolean before = BACKGROUND.get();
        BACKGROUND.set(true);
        try {
            work.run();
        } finally {
            BACKGROUND.set(before);
        }
    }

    /** False when calls are running short and anything optional should be skipped. */
    public boolean roomy(String apiKey) {
        return limiter.roomy(apiKey, System.nanoTime());
    }

    private final Map<String, JsonNode> pincodes = new ConcurrentHashMap<>();

    public JsonNode ndr(String apiKey, String awb, Instant deadline) {
        return call(apiKey, "/v1/ndr?awb=" + encode(awb), null, null, deadline);
    }

    public JsonNode shipment(String apiKey, String awb, Instant deadline) {
        return call(apiKey, "/v1/shipments/" + encode(awb), null, null, deadline);
    }

    public JsonNode pincode(String apiKey, String pincode, Instant deadline) {
        // Whether a pincode is served does not change within a day of running: ask once.
        JsonNode known = pincodes.get(pincode);
        if (known != null) {
            return known;
        }
        JsonNode answer = call(apiKey, "/v1/pincodes/" + encode(pincode), null, null, deadline);
        if (pincodes.size() < 1_000) {
            pincodes.put(pincode, answer);
        }
        return answer;
    }

    public JsonNode ndrPage(String apiKey, int page, int perPage, Instant deadline) {
        return call(apiKey, "/v1/ndr?page=" + page + "&per_page=" + perPage, null, null, deadline);
    }

    /** The sandbox makes a new failed delivery, for the demo chat. Returns its AWB. */
    public String sandboxNdr(String apiKey, String reason, String language, Instant deadline) {
        String body = json.createObjectNode()
                .put("reason_code", reason)
                .put("language", language)
                .put("customer_name", "Demo customer")
                .toString();
        // One attempt only: there is no idempotency key, so a retry could make a second delivery.
        if (!waitForSlot(apiKey, deadline)) {
            throw new TmsException(429, "RATE_LIMITED", 0);
        }
        try {
            return send(apiKey, "/v1/sandbox/ndr", body, null, deadline).path("awb").asText();
        } catch (TmsException e) {
            if (e.status() == 429) {
                limiter.pause(apiKey, System.nanoTime(), Math.max(1, e.retryAfterSeconds()));
            }
            throw e;
        }
    }

    /** action is the last part of the path: reattempt, address, payment-mode, rto or opt-out. */
    public JsonNode write(String apiKey, String awb, String action, String body, String idempotencyKey,
                          Instant deadline, BooleanSupplier stillWanted) {
        return call(apiKey, "/v1/shipments/" + encode(awb) + "/" + action, body, idempotencyKey, deadline,
                stillWanted);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private JsonNode call(String apiKey, String path, String body, String idempotencyKey, Instant deadline) {
        return call(apiKey, path, body, idempotencyKey, deadline, () -> true);
    }

    /** stillWanted is asked after any queueing, just before each send. */
    private JsonNode call(String apiKey, String path, String body, String idempotencyKey, Instant deadline,
                          BooleanSupplier stillWanted) {
        TmsException last = new TmsException(429, "RATE_LIMITED", 0);
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            long queued = System.nanoTime();
            boolean slot = waitForSlot(apiKey, deadline);
            long asked = System.nanoTime();
            if (!slot) {
                log.warn("timing tms {} gave up after waiting {} ms for our own rate limit", shown(path), ms(queued, asked));
                break;
            }
            if (!stillWanted.getAsBoolean()) {
                if (attempt == 0) {
                    throw new TmsException(409, WITHDRAWN, 0); // nothing was sent
                }
                break; // an earlier attempt may have landed: the caller looks
            }
            try {
                JsonNode answer = send(apiKey, path, body, idempotencyKey, deadline);
                log.info("timing tms {} ok in {} ms (rate limit wait {} ms)", shown(path), ms(asked, System.nanoTime()),
                        ms(queued, asked));
                return answer;
            } catch (TmsException e) {
                log.warn("timing tms {} {} in {} ms (rate limit wait {} ms, retry-after {} s)", shown(path), e.status(),
                        ms(asked, System.nanoTime()), ms(queued, asked), e.retryAfterSeconds());
                last = e;
                if (e.status() == 429) {
                    limiter.pause(apiKey, System.nanoTime(), Math.max(1, e.retryAfterSeconds()));
                }
                if (!e.retryable()) {
                    break;
                }
                long pause = e.status() == 429
                        ? Math.max(1, e.retryAfterSeconds()) * 1000
                        : (backoffMillis << attempt) + ThreadLocalRandom.current().nextLong(backoffMillis + 1);
                if (!sleepBefore(deadline, pause)) {
                    break;
                }
            }
        }
        throw last;
    }

    private static long ms(long from, long to) {
        return Duration.ofNanos(to - from).toMillis();
    }

    /** For the log: a pincode is part of someone's address. */
    private static String shown(String path) {
        return path.startsWith("/v1/pincodes/") ? "/v1/pincodes/*" : path;
    }

    private JsonNode send(String apiKey, String path, String body, String idempotencyKey, Instant deadline) {
        // At most 6 s per call, and no longer than the caller has left (but always at least 1 s).
        long millis = Math.clamp(Duration.between(Instant.now(), deadline).toMillis(), 1_000, 6_000);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofMillis(millis))
                .header("Authorization", "Bearer " + apiKey);
        if (body != null) {
            if (idempotencyKey != null) {
                request.header("Idempotency-Key", idempotencyKey);
            }
            request.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
        }
        try {
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 == 2) {
                return json.readTree(response.body());
            }
            throw new TmsException(response.statusCode(), errorCode(response.body()),
                    response.headers().firstValueAsLong("retry-after").orElse(0));
        } catch (IOException e) {
            throw new TmsException(0, "NO_ANSWER", 0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TmsException(0, "INTERRUPTED", 0);
        }
    }

    private String errorCode(String body) {
        try {
            return json.readTree(body).path("error").path("code").asText("UNKNOWN");
        } catch (IOException e) {
            return "UNKNOWN";
        }
    }

    private boolean waitForSlot(String apiKey, Instant deadline) {
        long wait;
        while ((wait = limiter.tryAcquire(apiKey, System.nanoTime(), BACKGROUND.get())) > 0) {
            if (!sleepBefore(deadline, Duration.ofNanos(wait).toMillis() + 1)) {
                return false;
            }
        }
        return true;
    }

    /** Sleeps, unless that would run past the deadline. */
    private static boolean sleepBefore(Instant deadline, long millis) {
        if (Instant.now().plusMillis(millis).isAfter(deadline)) {
            return false;
        }
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
