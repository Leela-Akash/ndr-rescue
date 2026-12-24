package com.ndrrescue;

import static org.assertj.core.api.Assertions.assertThat;

import com.ndrrescue.chat.ConversationService;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The TMS allows few calls a minute: spend as few as possible, and wait rather than fail. */
@SpringBootTest
@org.springframework.context.annotation.Import(EvalFlowTest.FixedClock.class)
class QueueTest {

    static final FakeTms TMS = new FakeTms();
    static final io.zonky.test.db.postgres.embedded.EmbeddedPostgres DB = EvalFlowTest.start();
    private static final long WINDOW_MS = 12_000;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.database-url", () -> DB.getJdbcUrl("postgres", "postgres"));
        registry.add("app.tms.base-url", TMS::url);
        registry.add("app.tms.calls-per-minute", () -> 6);
        registry.add("app.tms.window-ms", () -> WINDOW_MS);
        registry.add("app.tms.retry-every-ms", () -> 3_600_000);
        registry.add("app.secret", () -> "test-secret-that-is-long-enough-000");
    }

    @AfterAll
    static void stop() throws IOException {
        TMS.close();
    }

    @Autowired ConversationService conversations;
    @Autowired JdbcClient db;

    private final List<String> calls = new CopyOnWriteArrayList<>();

    @BeforeEach
    void clean() throws InterruptedException {
        Thread.sleep(WINDOW_MS); // the previous test's calls age out
        TMS.reset();
        calls.clear();
        TMS.onRequest = calls::add;
        db.sql("TRUNCATE conversations, messages, decisions, events").update();
    }

    private UUID start() {
        return conversations.start(FakeTms.KEY, "AWB1").orElseThrow().conversationId();
    }

    private String say(UUID id, String text) {
        return conversations.handle(id, text).orElseThrow().get(0);
    }

    /** Runs while the window is full, so the write inside it has to queue. */
    private void sayWhileQueued(UUID id, Runnable meanwhile) throws Exception {
        var customer = java.util.concurrent.CompletableFuture.runAsync(() -> conversations.handle(id, "tomorrow morning")); // silent is fine
        Thread.sleep(2_000);
        meanwhile.run();
        customer.get(60, java.util.concurrent.TimeUnit.SECONDS);
    }

    @Test
    void aTakeoverWhileAWriteIsQueuedStopsIt() throws Exception {
        UUID first = start();
        start();
        start();

        sayWhileQueued(first, () -> conversations.takeOver(first, true));

        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void aStopWhileAWriteIsQueuedStopsIt() throws Exception {
        UUID first = start();
        start();
        start();

        sayWhileQueued(first, () -> conversations.handle(first, "STOP"));

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @Test
    void whenCallsRunShortAnAddressChangeUsesTheCityAlreadyRead() {
        UUID id = start();
        assertThat(calls).containsExactly("/v1/ndr", "/v1/shipments/AWB1");
        start();
        calls.clear();

        say(id, "Flat 302, Shanti Apartments, Sector 21, near SBI ATM, pincode 560038");

        assertThat(calls).containsExactly("/v1/pincodes/560038", "/v1/shipments/AWB1/address");
    }

    @Test
    void aWriteWaitsForRoomInsteadOfGivingUp() {
        UUID first = start();
        start();
        start(); // six calls: the window is full

        String reply = say(first, "tomorrow morning");

        assertThat(TMS.writes).containsExactly("reattempt");
        assertThat(reply).contains("booked");
    }

    @Test
    void nearTheLimitAFreshBookingIsConfirmedWithoutAskingTheTms() {
        UUID id = start();
        start();
        say(id, "tomorrow morning"); // five of six used
        calls.clear();

        String reply = say(id, "yes, correct");

        assertThat(calls).isEmpty();
        assertThat(reply).contains("booked");
    }
}
