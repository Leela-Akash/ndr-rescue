package com.ndrrescue;

import static org.assertj.core.api.Assertions.assertThat;

import com.ndrrescue.chat.ConversationService;
import java.io.IOException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** A brand's limits are enforced, and the console puts a rupee figure on a rescue. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.context.annotation.Import(EvalFlowTest.FixedClock.class)
class BrandCostTest {

    static final FakeTms TMS = new FakeTms();
    static final io.zonky.test.db.postgres.embedded.EmbeddedPostgres DB = EvalFlowTest.start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.database-url", () -> DB.getJdbcUrl("postgres", "postgres"));
        registry.add("app.tms.base-url", TMS::url);
        registry.add("app.tms.retry-every-ms", () -> 3_600_000);
        registry.add("app.secret", () -> "test-secret-that-is-long-enough-000");
        // The fake TMS only knows the brand Plum. Here it allows rebooking only, in English only.
        registry.add("app.brands[0].name", () -> "Plum");
        registry.add("app.brands[0].tone", () -> "formal");
        registry.add("app.brands[0].actions", () -> "reschedule");
        registry.add("app.brands[0].languages", () -> "en");
    }

    @AfterAll
    static void stop() throws IOException {
        TMS.close();
    }

    @Autowired ConversationService conversations;
    @Autowired TestRestTemplate http;
    @Autowired JdbcClient db;

    @BeforeEach
    void clean() {
        TMS.reset();
        db.sql("TRUNCATE conversations, messages, decisions, events, model_usage").update();
    }

    private java.util.UUID start() {
        return conversations.start(FakeTms.KEY, "AWB1").orElseThrow().conversationId();
    }

    private String say(java.util.UUID id, String text) {
        return conversations.handle(id, text).orElseThrow().get(0);
    }

    @Test
    void anActionTheBrandDoesNotAllowIsNeverWritten() {
        var id = start();

        say(id, "I will pay online now");
        say(id, "cancel the order");
        String reply = say(id, "yes");

        assertThat(TMS.writes).isEmpty();
        assertThat(reply).contains("Plum team");
        assertThat(db.sql("SELECT needs_human FROM conversations").query(Boolean.class).single()).isTrue();
    }

    @Test
    void anAllowedActionAndStopStillWork() {
        var id = start();

        say(id, "tomorrow morning");
        say(id, "STOP");

        assertThat(TMS.writes).containsExactly("reattempt", "opt-out");
    }

    @Test
    void theBrandsToneAndLanguagesApply() {
        var id = start();
        assertThat(db.sql("SELECT body FROM messages").query(String.class).single()).startsWith("Dear customer");

        assertThat(say(id, "क्या हुआ")).doesNotContainPattern("\\p{IsDevanagari}");
    }

    @Test
    void theConsoleShowsWhatARescueCosts() {
        say(start(), "tomorrow morning");
        db.sql("INSERT INTO model_usage (model, prompt_tokens, completion_tokens) "
                + "VALUES ('openai/gpt-oss-120b', 1000000, 1000000)").update();

        String page = http.withBasicAuth("demo", "rescue-demo").getForObject("/console", String.class);

        // $0.33 + $0.71 at 92 rupees, plus two messages at 0.115, over one rescue.
        assertThat(page).contains("Cost per rescue", "95.91");
    }
}
