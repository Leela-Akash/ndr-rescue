package com.ndrrescue;

import static org.assertj.core.api.Assertions.assertThat;

import com.ndrrescue.chat.ConversationService;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** One chat in the console: takeover made plain, and a timeline that says what really happened. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.context.annotation.Import(EvalFlowTest.FixedClock.class)
class ChatViewTest {

    static final FakeTms TMS = new FakeTms();
    static final io.zonky.test.db.postgres.embedded.EmbeddedPostgres DB = EvalFlowTest.start();
    private static final String PASSWORD = "console-test-password";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.database-url", () -> DB.getJdbcUrl("postgres", "postgres"));
        registry.add("app.tms.base-url", TMS::url);
        registry.add("app.tms.retry-every-ms", () -> 3_600_000);
        registry.add("app.tms.backoff-ms", () -> 10);
        registry.add("app.tms.calls-per-minute", () -> 100_000);
        registry.add("app.secret", () -> "test-secret-that-is-long-enough-000");
        registry.add("app.console.password", () -> PASSWORD);
    }

    @AfterAll
    static void stop() throws IOException {
        TMS.close();
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcClient db;
    @Autowired ConversationService conversations;

    @BeforeEach
    void clean() {
        TMS.reset();
        db.sql("TRUNCATE conversations, messages, decisions, events").update();
    }

    private UUID start(String source) {
        return conversations.start(FakeTms.KEY, "AWB1", source).orElseThrow().conversationId();
    }

    private String page(String user, String password, UUID id) {
        return http.withBasicAuth(user, password).getForObject("/console/chats/" + id, String.class);
    }

    private String page(UUID id) {
        return page("ops", PASSWORD, id);
    }

    @Test
    void aDroppedChangeIsNotReportedAsNeverSent() {
        UUID id = start("EVAL");
        db.sql("INSERT INTO events (key_hash, awb, type, detail) "
                + "SELECT key_hash, awb, 'WRITE_SUPERSEDED', 'REATTEMPT' FROM conversations WHERE id = ?")
                .param(id).update();

        assertThat(page(id)).contains("was set aside and will not be sent").doesNotContain("before sending");
    }

    @Test
    void takeoverIsOneButtonAndTheScreenSaysTheAgentIsPaused() {
        UUID id = start("EVAL");
        assertThat(page(id)).contains(">Take over<", "The agent is replying").doesNotContain("The agent is paused");

        conversations.takeOver(id, true);

        assertThat(page(id)).contains(">Hand back to the agent<", "The agent is paused", ">Send reply<");
    }

    @Test
    void theDemoLoginIsToldWhyItCannotTakeOverAChatThatIsNotADemoChat() {
        UUID graded = start("EVAL");

        assertThat(page("demo", "rescue-demo", graded)).doesNotContain(">Take over<")
                .contains("The demo login can take over demo chats only", "href=\"/chat.html\"");
        assertThat(page("demo", "rescue-demo", start("WEB"))).contains(">Take over<");
    }

    @Test
    void aLostAnswerIsShownAsRetriedWithTheSameReferenceAndBookedOnce() {
        UUID id = start("EVAL");
        TMS.fail(FakeTms.Fault.DROP_AFTER_COMMIT, 1);

        conversations.handle(id, "tomorrow morning");

        assertThat(TMS.writes).containsExactly("reattempt");
        assertThat(TMS.idempotencyKeys).hasSize(2).containsOnly(TMS.idempotencyKeys.get(0));
        assertThat(page(id)).contains("retried with the same reference (2 tries)", "New delivery day saved in the TMS, once");
    }

    @Test
    void whenNoAnswerEverComesTheShipmentIsReadAndTheTimelineSaysSo() {
        UUID id = start("EVAL");
        TMS.fail(FakeTms.Fault.DROP_AFTER_COMMIT, 4);

        conversations.handle(id, "tomorrow morning");

        assertThat(TMS.writes).containsExactly("reattempt");
        assertThat(page(id)).contains("we read the shipment and the change was there");
    }

    @Test
    void aCleanWriteClaimsNoRetry() {
        UUID id = start("EVAL");

        conversations.handle(id, "tomorrow morning");

        assertThat(page(id)).contains("New delivery day saved in the TMS").doesNotContain("retried", "once");
    }

    @Test
    void anUnconfirmedChangeIsSaidToBeUnconfirmed() {
        UUID id = start("EVAL");
        TMS.fail(FakeTms.Fault.ERROR_BEFORE_COMMIT, 4);

        conversations.handle(id, "tomorrow morning");

        assertThat(TMS.writes).isEmpty();
        assertThat(page(id)).contains("The TMS has not confirmed", "(4 tries)")
                .doesNotContain("saved in the TMS");
    }
}
