package com.ndrrescue;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The public chat page a judge uses: a sandbox NDR is made and the customer types in the browser. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ChatPageTest {

    static final FakeTms TMS = new FakeTms();
    static final io.zonky.test.db.postgres.embedded.EmbeddedPostgres DB = EvalFlowTest.start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.database-url", () -> DB.getJdbcUrl("postgres", "postgres"));
        registry.add("app.tms.base-url", TMS::url);
        registry.add("app.tms.retry-every-ms", () -> 3_600_000);
        registry.add("app.tms.demo-api-key", () -> FakeTms.KEY);
        registry.add("app.eval-enabled", () -> true);
        registry.add("app.secret", () -> "test-secret-that-is-long-enough-000");
    }

    @AfterAll
    static void stop() throws IOException {
        TMS.close();
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcClient db;

    @BeforeEach
    void clean() {
        TMS.reset();
        db.sql("TRUNCATE conversations, messages, decisions, events").update();
    }

    private JsonNode startChat() {
        return http.postForObject("/chat/api/start", Map.of("reason", "CUSTOMER_NOT_REACHABLE", "language", "en"),
                JsonNode.class);
    }

    @Test
    void thePageIsPublicAndTheRootLeadsToIt() {
        assertThat(http.getForObject("/chat.html", String.class)).contains("NDR Rescue", "rescue-demo");
        assertThat(http.getForObject("/", String.class)).contains("NDR Rescue");
    }

    @Test
    void aVisitorStartsAChatAndBooksADelivery() {
        JsonNode started = startChat();
        String id = started.get("id").asText();
        assertThat(started.get("messages").get(0).get("text").asText()).isNotBlank();

        http.postForObject("/chat/api/" + id + "/messages", Map.of("text", "tomorrow morning"), JsonNode.class);
        JsonNode chat = http.getForObject("/chat/api/" + id, JsonNode.class);

        assertThat(TMS.writes).containsExactly("reattempt");
        assertThat(chat.get("messages")).hasSize(3);
        assertThat(chat.get("writes").get(0).asText()).contains("REATTEMPT");
        assertThat(db.sql("SELECT source FROM conversations").query(String.class).single()).isEqualTo("WEB");
    }

    @Test
    void aGradersChatCannotBeReadOrWrittenFromThePage() {
        String id = http.postForObject("/api/eval/conversations", Map.of("awb", "AWB1", "tms_api_key", FakeTms.KEY),
                JsonNode.class).get("conversation_id").asText();

        assertThat(http.getForEntity("/chat/api/" + id, String.class).getStatusCode().value()).isEqualTo(404);
        assertThat(http.postForEntity("/chat/api/" + id + "/messages", Map.of("text", "stop"), String.class)
                .getStatusCode().value()).isEqualTo(404);
        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void anUnknownReasonOrLanguageIsRefused() {
        assertThat(http.postForEntity("/chat/api/start", Map.of("reason", "NONSENSE", "language", "en"),
                String.class).getStatusCode().value()).isEqualTo(400);
    }
}
