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
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;

/** The ops console end to end: login, list, chat view, takeover and metrics. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.context.annotation.Import(EvalFlowTest.FixedClock.class)
class ConsoleTest {

    static final FakeTms TMS = new FakeTms();
    static final io.zonky.test.db.postgres.embedded.EmbeddedPostgres DB = EvalFlowTest.start();
    private static final String PASSWORD = "console-test-password";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.database-url", () -> DB.getJdbcUrl("postgres", "postgres"));
        registry.add("app.tms.base-url", TMS::url);
        registry.add("app.tms.retry-every-ms", () -> 3_600_000);
        registry.add("app.eval-enabled", () -> true);
        registry.add("app.secret", () -> "test-secret-that-is-long-enough-000");
        registry.add("app.console.password", () -> PASSWORD);
    }

    @AfterAll
    static void stop() throws IOException {
        TMS.close();
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcClient db;
    @Autowired com.ndrrescue.chat.ConversationService conversations;

    @BeforeEach
    void clean() {
        TMS.reset();
        db.sql("TRUNCATE conversations, messages, decisions, events").update();
    }

    private String start() {
        return http.postForObject("/api/eval/conversations", Map.of("awb", "AWB1", "tms_api_key", FakeTms.KEY),
                JsonNode.class).get("conversation_id").asText();
    }

    private JsonNode say(String id, String text) {
        return http.postForObject("/api/eval/conversations/" + id + "/messages", Map.of("text", text),
                JsonNode.class);
    }

    private String page(String path) {
        ResponseEntity<String> response = http.withBasicAuth("ops", PASSWORD).getForEntity(path, String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return response.getBody();
    }

    private int post(String path, Map<String, String> fields, String fetchSite) {
        var form = new LinkedMultiValueMap<String, String>();
        fields.forEach(form::add);
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        headers.set("Sec-Fetch-Site", fetchSite);
        return http.withBasicAuth("ops", PASSWORD)
                .exchange(path, HttpMethod.POST, new HttpEntity<>(form, headers), String.class)
                .getStatusCode().value();
    }

    @Test
    void nothingIsShownWithoutTheRightPassword() {
        start();

        for (ResponseEntity<String> response : java.util.List.of(
                http.getForEntity("/console", String.class),
                http.getForEntity(java.net.URI.create(http.getRootUri() + "/%63onsole"), String.class),
                http.withBasicAuth("ops", "wrong").getForEntity("/console", String.class))) {
            assertThat(response.getStatusCode().value()).isEqualTo(401);
        }
    }

    @Test
    void listsChatsWithFiltersTimelineAndMetricsAndNeverTheKey() {
        String id = start();
        say(id, "tomorrow morning");

        String list = page("/console?status=RESCUED&lang=EN");
        String chat = page("/console/chats/" + id);

        assertThat(list).contains("AWB1", "Plum", "1 (100%)");
        assertThat(page("/console?status=OPTED_OUT")).doesNotContain("AWB1");
        assertThat(chat).contains("tomorrow morning", "booked", "WRITE_SUCCEEDED");
        assertThat(list + chat).doesNotContain(FakeTms.KEY);
    }

    @Test
    void afterTakeoverTheAgentIsSilentButStopStillWorks() {
        String id = start();
        assertThat(post("/console/chats/" + id + "/takeover", Map.of("on", "true"), "same-origin")).isLessThan(400);

        assertThat(say(id, "tomorrow morning").get("messages")).isEmpty();
        post("/console/chats/" + id + "/reply", Map.of("text", "This is Asha from the desk"), "same-origin");

        assertThat(page("/console/chats/" + id)).contains("This is Asha from the desk", "Ops desk");
        assertThat(TMS.writes).isEmpty();
        say(id, "STOP");
        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @Test
    void theListAndTheOpenChatRefreshThemselvesWhileVisible() {
        String id = start();

        for (String url : new String[] {"/console", "/console/chats/" + id}) {
            assertThat(page(url)).contains("data-live=", "setInterval", "document.hidden");
        }
    }

    @Test
    void takeoverInTheMiddleOfAMessageStopsTheWriteAndTheReply() {
        String id = start();
        TMS.onRequest = path -> {
            if (path.startsWith("/v1/pincodes/")) {
                conversations.takeOver(java.util.UUID.fromString(id), true);
            }
        };

        JsonNode reply = say(id, "new address Flat 9, Sea View, near City Mall, 600099");

        assertThat(reply.get("messages")).isEmpty();
        assertThat(TMS.writes).isEmpty();
        assertThat(page("/console/chats/" + id)).contains("TAKEOVER");
    }

    @Test
    void theDemoLoginSeesNoAddressOrNumberAndCannotActOnAnEvalChat() {
        String id = start();
        say(id, "new address Flat 9, Sea View, near City Mall, 600020");
        say(id, "my other number is 98765 43210");
        var demo = http.withBasicAuth("demo", "rescue-demo");

        String chat = demo.getForObject("/console/chats/" + id, String.class);

        assertThat(chat).contains("[address hidden]").doesNotContain("Flat 9", "Sea View", "600020", "City Mall",
                "98765", "43210");
        assertThat(page("/console/chats/" + id)).contains("Flat 9", "600020");
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        var form = new LinkedMultiValueMap<String, String>();
        form.add("on", "true");
        assertThat(demo.exchange("/console/chats/" + id + "/takeover", HttpMethod.POST,
                new HttpEntity<>(form, headers), String.class).getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void aModelThatCannotAnswerIsShownOnTheChatAndTheList() {
        String id = start();

        say(id, "blorp the flumph whenever");

        assertThat(page("/console/chats/" + id)).contains("MODEL_FAILED");
        assertThat(page("/console")).contains("Language model not connected", "1 message(s) in 24 h");
    }

    @Test
    void aFormOnAnotherSiteCannotActForTheDesk() {
        String id = start();

        assertThat(post("/console/chats/" + id + "/takeover", Map.of("on", "true"), "cross-site")).isEqualTo(403);
    }

    @Test
    void customerTextIsShownAsTextNotAsHtml() {
        String id = start();
        say(id, "<script>alert(1)</script>");

        assertThat(page("/console/chats/" + id)).doesNotContain("<script>alert").contains("&lt;script&gt;");
    }
}
