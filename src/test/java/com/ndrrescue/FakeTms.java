package com.ndrrescue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import java.util.concurrent.Executors;

/**
 * In-process TMS that behaves like the sandbox (probed 24 Dec), including the ways it fails.
 * Like the real one, a return keeps the old next_attempt and only changes the status.
 */
public class FakeTms implements AutoCloseable {

    public static final String KEY = "test-key";

    /** How the next writes misbehave. */
    public enum Fault { NONE, DROP_AFTER_COMMIT, ERROR_BEFORE_COMMIT, RATE_LIMIT, REJECT }

    private final ObjectMapper json = new ObjectMapper();
    private final HttpServer server;
    private final Map<String, String> idempotency = new ConcurrentHashMap<>();
    /** One line per committed write: the event detail. */
    public final List<String> timeline = new ArrayList<>();
    /** One entry per committed write: the endpoint, e.g. "reattempt". */
    public final List<String> writes = new ArrayList<>();
    public final List<String> idempotencyKeys = new ArrayList<>();
    private final List<String> events = new ArrayList<>();
    private volatile Fault fault = Fault.NONE;
    private volatile int faultsLeft;
    private volatile long writeDelayMillis;
    private volatile String reason;
    /** Runs when a request for this path arrives, so a test can act in the middle of a message. */
    public volatile java.util.function.Consumer<String> onRequest = path -> { };
    private ObjectNode shipment;
    public volatile boolean optedOut;
    public volatile String attemptedAt = "";
    /** Set to serve the NDR list in pages: one body for each page number, from 1. */
    public volatile List<String> ndrPages;
    public volatile int sandboxStatus = 201;

    public FakeTms() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.createContext("/", this::handle);
        reset();
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public synchronized void fail(Fault kind, int times) {
        this.fault = kind;
        this.faultsLeft = times;
    }

    public void slowWrites(long millis) {
        this.writeDelayMillis = millis;
    }

    public void reason(String code) {
        this.reason = code;
    }

    /** The NDR desk changes the shipment behind the agent's back. */
    public synchronized void deskReturns() {
        shipment.put("status", "RTO_CONFIRMED");
    }

    public synchronized JsonNode state() {
        return shipment.deepCopy();
    }

    public synchronized void reset() {
        onRequest = path -> { };
        timeline.clear();
        writes.clear();
        events.clear();
        idempotencyKeys.clear();
        idempotency.clear();
        optedOut = false;
        attemptedAt = "";
        ndrPages = null;
        sandboxStatus = 201;
        writeDelayMillis = 0;
        reason = "CUSTOMER_NOT_REACHABLE";
        shipment = json.createObjectNode().put("awb", "AWB1").put("status", "NDR").put("payment_mode", "COD");
        shipment.putObject("address").put("line1", "108, Civil Lines").put("city", "Mumbai").put("pincode", "400013");
        fail(Fault.NONE, 0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        onRequest.accept(path);
        if (!("Bearer " + KEY).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            send(exchange, 401, "{\"error\":{\"code\":\"UNAUTHORIZED\"}}");
        } else if (path.equals("/v1/ndr") && ndrPages != null
                && exchange.getRequestURI().getQuery().startsWith("page=")) {
            String query = exchange.getRequestURI().getQuery();
            send(exchange, 200, ndrPages.get(Integer.parseInt(query.replaceAll(".*\\bpage=(\\d+).*", "$1")) - 1));
        } else if (path.equals("/v1/ndr")) {
            send(exchange, 200, "{\"data\":[{\"ndr_id\":\"N1\",\"awb\":\"AWB1\",\"brand\":\"Plum\",\"reason_code\":\""
                    + reason + "\",\"attempted_at\":\"" + attemptedAt + "\",\"customer\":{\"preferred_language\":null}}],"
                    + "\"total\":1,\"next_page\":null}");
        } else if (path.equals("/v1/sandbox/ndr")) {
            send(exchange, sandboxStatus, "{\"awb\":\"AWB1\"}");
        } else if (path.startsWith("/v1/pincodes/")) {
            String pin = path.substring(path.lastIndexOf('/') + 1);
            boolean valid = pin.matches("\\d{6}");
            send(exchange, 200, "{\"pincode\":\"" + pin + "\",\"valid\":" + valid + ",\"serviceable\":"
                    + (valid && !pin.equals("999999") && !pin.equals("110001")) + "}");
        } else if (path.equals("/v1/shipments/AWB1")) {
            send(exchange, 200, shipment());
        } else if (path.startsWith("/v1/shipments/AWB1/")) {
            pause();
            write(exchange, path.substring(path.lastIndexOf('/') + 1));
        } else {
            send(exchange, 404, "{\"error\":{\"code\":\"NOT_FOUND\"}}");
        }
    }

    private void pause() {
        try {
            Thread.sleep(writeDelayMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private synchronized void write(HttpExchange exchange, String action) throws IOException {
        JsonNode body = json.readTree(exchange.getRequestBody());
        String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        idempotencyKeys.add(key);
        Fault now = faultsLeft > 0 ? fault : Fault.NONE;
        if (now != Fault.NONE) {
            faultsLeft--;
        }
        if (now == Fault.REJECT) {
            send(exchange, 422, "{\"error\":{\"code\":\"VALIDATION\"}}");
            return;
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
            if (optedOut) {
                send(exchange, 409, "{\"error\":{\"code\":\"OPTED_OUT\"}}");
                return;
            }
            apply(action, body);
            writes.add(action);
            response = shipment();
            idempotency.put(key, response);
        }
        if (now == Fault.DROP_AFTER_COMMIT) {
            exchange.close();
            return;
        }
        send(exchange, 200, response);
    }

    private void apply(String action, JsonNode body) {
        String event;
        String detail;
        switch (action) {
            case "reattempt" -> {
                shipment.put("status", "REATTEMPT_SCHEDULED");
                shipment.set("next_attempt", json.createObjectNode()
                        .put("date", body.get("date").asText()).put("slot", body.get("slot").asText()));
                event = "REATTEMPT_SCHEDULED";
                detail = body.get("date").asText() + " " + body.get("slot").asText() + ": " + body.get("note").asText();
            }
            case "address" -> {
                shipment.set("address", body);
                event = "ADDRESS_UPDATED";
                detail = body.get("line1").asText() + ", " + body.get("pincode").asText();
            }
            case "payment-mode" -> {
                shipment.put("payment_mode", "PREPAID_PENDING");
                event = "PAYMENT_LINK_SENT";
                detail = "https://pay.example/AWB1";
            }
            case "rto" -> {
                shipment.put("status", "RTO_CONFIRMED");
                event = "RTO_CONFIRMED";
                detail = body.get("reason").asText();
            }
            default -> {
                optedOut = true;
                event = "CUSTOMER_OPTED_OUT";
                detail = "";
            }
        }
        timeline.add(detail);
        events.add(event);
    }

    private synchronized String shipment() {
        ObjectNode copy = shipment.deepCopy().put("opted_out", optedOut);
        var lines = copy.putArray("timeline");
        for (int i = 0; i < timeline.size(); i++) {
            lines.addObject().put("event", events.get(i)).put("detail", timeline.get(i));
        }
        return copy.toString();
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
