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
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The only class that talks to the TMS. Every call is rate limited and retried until the deadline.
 * Retrying a write is safe because the caller passes the same Idempotency-Key and the same body.
 */
@Component
public class TmsClient {

    private static final int ATTEMPTS = 4;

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

    public JsonNode ndr(String apiKey, String awb, Instant deadline) {
        return call(apiKey, "/v1/ndr?awb=" + encode(awb), null, null, deadline);
    }

    public JsonNode shipment(String apiKey, String awb, Instant deadline) {
        return call(apiKey, "/v1/shipments/" + encode(awb), null, null, deadline);
    }

    public JsonNode pincode(String apiKey, String pincode, Instant deadline) {
        return call(apiKey, "/v1/pincodes/" + encode(pincode), null, null, deadline);
    }

    /** action is the last part of the path: reattempt, address, payment-mode, rto or opt-out. */
    public JsonNode write(String apiKey, String awb, String action, String body, String idempotencyKey,
                          Instant deadline) {
        return call(apiKey, "/v1/shipments/" + encode(awb) + "/" + action, body, idempotencyKey, deadline);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private JsonNode call(String apiKey, String path, String body, String idempotencyKey, Instant deadline) {
        TmsException last = new TmsException(429, "RATE_LIMITED", 0);
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            if (!waitForSlot(apiKey, deadline)) {
                break;
            }
            try {
                return send(apiKey, path, body, idempotencyKey, deadline);
            } catch (TmsException e) {
                last = e;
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

    private JsonNode send(String apiKey, String path, String body, String idempotencyKey, Instant deadline) {
        // At most 6 s per call, and no longer than the caller has left (but always at least 1 s).
        long millis = Math.clamp(Duration.between(Instant.now(), deadline).toMillis(), 1_000, 6_000);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofMillis(millis))
                .header("Authorization", "Bearer " + apiKey);
        if (body != null) {
            request.header("Content-Type", "application/json")
                    .header("Idempotency-Key", idempotencyKey)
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
        while ((wait = limiter.tryAcquire(apiKey, System.nanoTime())) > 0) {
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
