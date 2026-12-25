package com.ndrrescue;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.ndrrescue.chat.ConversationService;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The console dashboard: the queue, search, source labels and the client's own measures. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.context.annotation.Import(EvalFlowTest.FixedClock.class)
class DashboardTest {

    static final FakeTms TMS = new FakeTms();
    static final io.zonky.test.db.postgres.embedded.EmbeddedPostgres DB = EvalFlowTest.start();
    private static final String PASSWORD = "console-test-password";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.database-url", () -> DB.getJdbcUrl("postgres", "postgres"));
        registry.add("app.tms.base-url", TMS::url);
        registry.add("app.tms.retry-every-ms", () -> 3_600_000);
        registry.add("app.tms.calls-per-minute", () -> 100_000);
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
    @Autowired ConversationService conversations;

    @BeforeEach
    void clean() {
        TMS.reset();
        db.sql("TRUNCATE conversations, messages, decisions, events").update();
    }

    private UUID start(String source) {
        return conversations.start(FakeTms.KEY, "AWB1", source).orElseThrow().conversationId();
    }

    private String page(String path) {
        return http.withBasicAuth("ops", PASSWORD).getForObject(URI.create(http.getRootUri() + path), String.class);
    }

    private static String queue(String page) {
        int from = page.indexOf("id=\"queue\"");
        return page.substring(from, page.indexOf("</section>", from));
    }

    private static String table(String page) {
        int from = page.indexOf("id=\"all\"");
        return page.substring(from, page.indexOf("</section>", from));
    }

    @Test
    void theQueueShowsTheNewestSoThatOldSilentChatsCannotHideANewOne() {
        for (int i = 0; i < 9; i++) {
            UUID old = start("EVAL");
            db.sql("UPDATE conversations SET needs_human = true, awb = ?, created_at = now() - make_interval(mins => ?) "
                    + "WHERE id = ?").params("OLD" + i, 100 - i, old).update();
        }
        UUID fresh = start("EVAL");
        db.sql("UPDATE conversations SET needs_human = true, awb = 'NEWEST' WHERE id = ?").param(fresh).update();

        assertThat(queue(page("/console"))).contains("NEWEST").doesNotContain("OLD0");
    }

    private void say(UUID id, String text) {
        http.postForObject("/api/eval/conversations/" + id + "/messages", Map.of("text", text), JsonNode.class);
    }

    /** What was done stays done: a STOP afterwards, or in the same message, does not take it off the counts. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "tomorrow morning                              | please stop messaging me | delivery booked          | 1 | 0",
            "deliver tomorrow evening and stop messaging me |                          | delivery booked          | 1 | 0",
            "send me the payment link                      | please stop messaging me | online payment link sent | 1 | 0",
            "I do not want it, return it                   | yes;please stop messaging me | return requested     | 0 | 1"})
    void aChatThatOptedOutStillCountsWhatWasDone(String first, String then, String saved, int rescued, int returning) {
        UUID id = start("EVAL");
        say(id, first);
        if (then != null) {
            for (String next : then.split(";")) {
                say(id, next);
            }
        }
        assertThat(TMS.writes).contains("opt-out").hasSizeGreaterThan(1);

        String list = page("/console");

        assertThat(table(list)).contains("Opted out · " + saved);
        assertThat(page("/console/chats/" + id)).contains("Opted out · " + saved);
        assertThat(list).containsPattern("Rescued</dt>\\s*<dd>" + rescued + " \\(")
                .containsPattern("Resolved</dt>\\s*<dd>1</dd>")
                .contains(rescued + " rescued + " + returning + " returning", "1 opted out")
                .contains(rescued == 1 ? "up to ₹150–200" : "Return freight avoided</dt>");
        if (rescued == 1) {
            assertThat(list).containsPattern("Cost per rescue \\(estimate\\)</dt>\\s*<dd>₹");
        }
    }

    @Test
    void aBookedParcelThatLaterNeedsAPersonIsNotCountedAsRescued() {
        UUID id = start("EVAL");
        say(id, "tomorrow morning");
        db.sql("UPDATE conversations SET needs_human = true WHERE id = ?").param(id).update();

        assertThat(page("/console")).containsPattern("Rescued</dt>\\s*<dd>0 \\(").contains("0 rescued + 0 returning");

        say(id, "please stop messaging me");
        assertThat(page("/console")).containsPattern("Rescued</dt>\\s*<dd>0 \\(");
    }

    @Test
    void anOptOutWithNothingSavedSaysOnlyThat() {
        UUID id = start("EVAL");
        say(id, "please stop messaging me");

        assertThat(table(page("/console"))).contains("Opted out").doesNotContain("Opted out ·");
        assertThat(page("/console")).contains("0 rescued + 0 returning", "1 opted out");
    }

    @Test
    void theBrandSettingsAreShownAndCannotBeChangedFromThePage() {
        String page = http.withBasicAuth("demo", "rescue-demo").getForObject("/console/brands", String.class);

        assertThat(page).contains("Brand settings", "Any other brand", "Change the delivery day")
                .doesNotContain("<form", "<input");
    }

    @Test
    void chatsThatNeedAPersonAreQueuedAtTheTopWithTheReason() {
        UUID id = start("EVAL");
        assertThat(queue(page("/console"))).contains("Nothing is waiting");

        conversations.takeOver(id, true);
        String list = page("/console");

        assertThat(queue(list)).contains("AWB1", "A person has taken over", "/console/chats/" + id);
        assertThat(list.indexOf("id=\"queue\"")).isLessThan(list.indexOf("id=\"all\""));
    }

    @Test
    void anUnansweredDemoChatReachesTheQueueMinutesAfterItsReminderAndAFeedChatAfterHalfAnHour() {
        start("WEB");
        db.sql("UPDATE conversations SET reminded_at = now() - interval '3 minutes'").update();
        assertThat(queue(page("/console"))).contains("AWB1", "No reply after the reminder");

        db.sql("UPDATE conversations SET source = 'FEED'").update();
        assertThat(queue(page("/console"))).contains("Nothing is waiting");
    }

    @Test
    void everyChatSaysWhereItCameFromAndCanBeFilteredByIt() {
        start("EVAL");
        assertThat(table(page("/console"))).contains("Test API");
        start("WEB");

        assertThat(table(page("/console"))).contains("Test API", "Demo chat");
        assertThat(table(page("/console?source=WEB"))).contains("class=\"tag\">Demo chat").doesNotContain("class=\"tag\">Test API");
        assertThat(page("/console?source=WEB")).contains("Counting demo chats only");
    }

    @Test
    void searchFindsByShipmentOrBrandAndNeverByMessageText() {
        UUID id = start("EVAL");
        http.postForObject("/api/eval/conversations/" + id + "/messages",
                Map.of("text", "new address Flat 9, Sea View, near City Mall, 600020"), JsonNode.class);

        assertThat(table(page("/console?q=awb"))).contains("AWB1");
        assertThat(table(page("/console?q=plum"))).contains("AWB1");
        for (String hidden : new String[] {"Sea View", "600020", "City Mall", "Flat 9"}) {
            assertThat(table(page("/console?q=" + URLEncoder.encode(hidden, StandardCharsets.UTF_8))))
                    .contains("No conversations match").doesNotContain("AWB1");
        }
        assertThat(page("/console?q=%25")).contains("No conversations match");
        assertThat(page("/console?q=%3Cscript%3E")).doesNotContain("<script>\"").doesNotContain("value=\"<script>");
    }

    @Test
    void timeToResolveIsTheMedianAsTheClientAskedNotTheAverage() {
        for (int minutes : new int[] {1, 2, 30}) {
            UUID id = start("EVAL");
            http.postForObject("/api/eval/conversations/" + id + "/messages",
                    Map.of("text", "pay online, send me the link"), JsonNode.class);
            db.sql("UPDATE decisions SET updated_at = now() WHERE conversation_id = ?").param(id).update();
            db.sql("UPDATE conversations SET created_at = now() - make_interval(mins => ?) WHERE id = ?")
                    .params(minutes, id).update();
            db.sql("UPDATE decisions SET status = 'SUCCEEDED' WHERE conversation_id = ?").param(id).update();
            db.sql("INSERT INTO decisions (id, conversation_id, key_hash, awb, kind, body, status) "
                    + "SELECT ?, id, key_hash, awb, 'PAYMENT', '{}', 'SUCCEEDED' FROM conversations WHERE id = ? "
                    + "AND NOT EXISTS (SELECT 1 FROM decisions WHERE conversation_id = ?)")
                    .params(UUID.randomUUID(), id, id).update();
        }

        assertThat(page("/console")).containsPattern("Median time to resolve</dt>\\s*<dd>2\\.0 min");
    }

    @Test
    void reachWithinThirtyMinutesCountsFeedContactsOnly() {
        assertThat(page("/console")).containsPattern("Reached within 30 min</dt>\\s*<dd>—");
        TMS.attemptedAt = Instant.now().minusSeconds(300).toString();
        start("FEED");
        db.sql("UPDATE conversations SET source = 'EVAL', awb = 'AWB0'").update();
        TMS.attemptedAt = Instant.now().minusSeconds(3_000).toString();
        start("FEED");
        assertThat(page("/console")).containsPattern("Reached within 30 min</dt>\\s*<dd>0%");

        db.sql("UPDATE conversations SET source = 'FEED' WHERE awb = 'AWB0'").update();
        assertThat(page("/console")).containsPattern("Reached within 30 min</dt>\\s*<dd>50%");
    }

    @Test
    void savedFreightIsShownAsAnUpperBoundThatDependsOnDelivery() {
        UUID id = start("EVAL");
        http.postForObject("/api/eval/conversations/" + id + "/messages", Map.of("text", "tomorrow morning"),
                JsonNode.class);

        assertThat(page("/console")).contains("up to ₹150–200", "if delivered");
    }
}
