package com.ndrrescue;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
@org.springframework.context.annotation.Import(EvalFlowTest.FixedClock.class)
class ChatPageTest {

    static final FakeTms TMS = new FakeTms();
    static final io.zonky.test.db.postgres.embedded.EmbeddedPostgres DB = EvalFlowTest.start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.database-url", () -> DB.getJdbcUrl("postgres", "postgres"));
        registry.add("app.tms.base-url", TMS::url);
        registry.add("app.tms.calls-per-minute", () -> 100_000);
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

    private ResponseEntity<JsonNode> call(HttpMethod method, String url, String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.set("X-Chat-Token", token);
        }
        return http.exchange(url, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    @Test
    void knowingAChatsIdIsNotEnoughToReadOrWriteIt() {
        String id = startChat().get("id").asText();
        String other = startChat().get("token").asText();

        for (String token : new String[] {null, "guess", other}) {
            assertThat(call(HttpMethod.GET, "/chat/api/" + id, token, null).getStatusCode().value()).isEqualTo(404);
            assertThat(call(HttpMethod.POST, "/chat/api/" + id + "/messages", token, Map.of("text", "stop"))
                    .getStatusCode().value()).isEqualTo(404);
        }
        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void theChatPageCannotTakeEveryThread() throws Exception {
        TMS.onRequest = path -> {
            if (path.equals("/v1/sandbox/ndr")) {
                pause(1_500);
            }
        };
        var pool = Executors.newFixedThreadPool(6);
        List<Callable<Integer>> starts = Collections.nCopies(6, () -> http.postForEntity("/chat/api/start",
                Map.of("reason", "CUSTOMER_NOT_REACHABLE", "language", "en"), String.class).getStatusCode().value());
        List<Integer> statuses = new ArrayList<>();
        for (var done : pool.invokeAll(starts)) {
            statuses.add(done.get());
        }
        pool.shutdown();

        assertThat(statuses).contains(503).contains(200);
    }

    @Test
    void aFailedSandboxCreateIsNotRepeated() {
        AtomicInteger creates = new AtomicInteger();
        TMS.sandboxStatus = 500;
        TMS.onRequest = path -> {
            if (path.equals("/v1/sandbox/ndr")) {
                creates.incrementAndGet();
            }
        };

        http.postForEntity("/chat/api/start", Map.of("reason", "CUSTOMER_NOT_REACHABLE", "language", "en"),
                String.class);

        assertThat(creates).hasValue(1);
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void thePageIsPublicAndTheRootLeadsToIt() {
        assertThat(http.getForObject("/chat.html", String.class)).contains("NDR Rescue", "rescue-demo");
        assertThat(http.getForObject("/", String.class)).contains("NDR Rescue", "href=\"/chat.html\"", "href=\"/console\"",
                "rescue-demo", "github.com/Leela-Akash/ndr-rescue", "ARCHITECTURE.md");
    }

    @Test
    void aVisitorStartsAChatAndBooksADelivery() {
        JsonNode started = startChat();
        String id = started.get("id").asText();
        assertThat(started.get("messages").get(0).get("text").asText()).isNotBlank();

        String token = started.get("token").asText();
        call(HttpMethod.POST, "/chat/api/" + id + "/messages", token, Map.of("text", "tomorrow morning"));
        JsonNode chat = call(HttpMethod.GET, "/chat/api/" + id, token, null).getBody();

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
    void theTmsPanelSaysWhatHappenedAndNeverTheAddress() {
        JsonNode started = startChat();

        JsonNode chat = call(HttpMethod.POST, "/chat/api/" + started.get("id").asText() + "/messages",
                started.get("token").asText(),
                Map.of("text", "new address Flat 9, Sea View, near City Mall, 600020")).getBody();

        assertThat(chat.get("steps").toString()).contains("New address saved in the TMS")
                .doesNotContain("Sea View", "600020", "City Mall");
        assertThat(chat.get("messages").get(1).get("at").asText()).matches("\\d\\d:\\d\\d");
    }

    @Test
    void severalJudgesInOneHourAreNotLockedOut() {
        for (int i = 0; i < 40; i++) {
            assertThat(startChat().has("id")).isTrue();
        }
    }

    /** A list that scrolls must be reachable by keyboard; axe only notices once it is long. */
    @Test
    void theMessageAreaCanBeReachedByKeyboardAndHinglishCanBeChosen() {
        String page = http.getForObject("/chat.html", String.class);

        assertThat(page).containsPattern("<div id=\"log\"[^>]*tabindex=\"0\"");
        assertThat(page).contains("<option value=\"hinglish\">", "opted out. Nobody can message them", "saturday");
    }

    @Test
    void anUnknownReasonOrLanguageIsRefused() {
        assertThat(http.postForEntity("/chat/api/start", Map.of("reason", "NONSENSE", "language", "en"),
                String.class).getStatusCode().value()).isEqualTo(400);
    }
}
