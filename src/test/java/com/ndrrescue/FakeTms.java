package com.ndrrescue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** In-process TMS that behaves like the sandbox, including the ways it fails. */
public class FakeTms implements AutoCloseable {

    public static final String KEY = "test-key";

    /** How the next writes misbehave. */
    public enum Fault { NONE, DROP_AFTER_COMMIT, ERROR_BEFORE_COMMIT, RATE_LIMIT }

    private final ObjectMapper json = new ObjectMapper();
    private final HttpServer server;
    private final Map<String, String> idempotency = new ConcurrentHashMap<>();
    public final List<String> timeline = new ArrayList<>();
    public final List<String> idempotencyKeys = new ArrayList<>();
    private volatile Fault fault = Fault.NONE;
    private volatile int faultsLeft;
    private volatile JsonNode nextAttempt;
    public volatile boolean optedOut;

    public FakeTms() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", this::handle);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public synchronized void fail(Fault kind, int times) {
        this.fault = kind;
        this.faultsLeft = times;
    }

    public synchronized void reset() {
        timeline.clear();
        idempotencyKeys.clear();
        idempotency.clear();
        nextAttempt = null;
        optedOut = false;
        fail(Fault.NONE, 0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (!("Bearer " + KEY).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            send(exchange, 401, "{\"error\":{\"code\":\"UNAUTHORIZED\"}}");
        } else if (path.equals("/v1/ndr")) {
            send(exchange, 200, "{\"data\":[{\"ndr_id\":\"N1\",\"awb\":\"AWB1\",\"brand\":\"Plum\","
                    + "\"reason_code\":\"CUSTOMER_NOT_REACHABLE\"}],\"next_page\":null}");
        } else if (path.equals("/v1/shipments/AWB1")) {
            send(exchange, 200, shipment());
        } else if (path.equals("/v1/shipments/AWB1/reattempt")) {
            reattempt(exchange);
        } else {
            send(exchange, 404, "{\"error\":{\"code\":\"NOT_FOUND\"}}");
        }
    }

    private synchronized void reattempt(HttpExchange exchange) throws IOException {
        JsonNode body = json.readTree(exchange.getRequestBody());
        String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        idempotencyKeys.add(key);
        Fault now = faultsLeft > 0 ? fault : Fault.NONE;
        if (now != Fault.NONE) {
            faultsLeft--;
        }
        if (now == Fault.ERROR_BEFORE_COMMIT) {
            send(exchange, 500, "{\"error\":{\"code\":\"UPSTREAM\"}}");
            return;
        }
        if (now == Fault.RATE_LIMIT) {
            exchange.getResponseHeaders().add("retry-after", "1");
            send(exchange, 429, "{\"error\":{\"code\":\"RATE_LIMITED\"}}");
            return;
        }
        String response = idempotency.get(key);
        if (response == null) {
            nextAttempt = body;
            timeline.add(body.get("date").asText() + " " + body.get("slot").asText() + ": " + body.get("note").asText());
            response = shipment();
            idempotency.put(key, response);
        }
        if (now == Fault.DROP_AFTER_COMMIT) {
            exchange.close();
            return;
        }
        send(exchange, 200, response);
    }

    private synchronized String shipment() {
        var root = json.createObjectNode().put("awb", "AWB1").put("opted_out", optedOut);
        root.set("next_attempt", nextAttempt);
        var events = root.putArray("timeline");
        timeline.forEach(detail -> events.addObject().put("event", "REATTEMPT_SCHEDULED").put("detail", detail));
        return root.toString();
    }

    private void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
