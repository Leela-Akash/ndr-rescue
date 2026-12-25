package com.ndrrescue;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.ndrrescue.chat.ConversationService;
import java.io.IOException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The public home page: a guide for judges and a few counts that never wake the database twice. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.context.annotation.Import(EvalFlowTest.FixedClock.class)
class HomePageTest {

    static final FakeTms TMS = new FakeTms();
    static final io.zonky.test.db.postgres.embedded.EmbeddedPostgres DB = EvalFlowTest.start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.database-url", () -> DB.getJdbcUrl("postgres", "postgres"));
        registry.add("app.tms.base-url", TMS::url);
        registry.add("app.tms.retry-every-ms", () -> 3_600_000);
        registry.add("app.secret", () -> "test-secret-that-is-long-enough-000");
    }

    @AfterAll
    static void stop() throws IOException {
        TMS.close();
    }

    @Autowired TestRestTemplate http;
    @Autowired ConversationService conversations;

    @Test
    void theCountsArePublicHoldNothingPersonalAndAreRememberedSoThatTheDatabaseCanSleep() {
        conversations.start(FakeTms.KEY, "AWB1", "WEB");

        JsonNode first = http.getForObject("/stats", JsonNode.class);
        conversations.start(FakeTms.KEY, "AWB1", "WEB");
        JsonNode second = http.getForObject("/stats", JsonNode.class);

        assertThat(first.get("contacted").asInt()).isEqualTo(1);
        assertThat(second).isEqualTo(first);
        assertThat(first.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("contacted", "rescued", "resolved", "asOf");
        assertThat(http.getForObject("/", String.class)).doesNotContain("Median");
    }

    @Test
    void theHomePageGuidesAJudgeInNumberedSteps() {
        assertThat(http.getForObject("/", String.class))
                .contains("Two minutes", "Demo data", "class=\"flow\"", "class=\"tour\"", "fetch('/stats')",
                        "href=\"/chat.html\"", "href=\"/console\"", "rescue-demo");
    }

    /** A returning visitor gets the new styles, and a cached page is checked again before it is used. */
    @Test
    void theStylesheetLinkIsVersionedAndPagesAreRevalidated() {
        for (String path : new String[] {"/", "/chat.html"}) {
            var page = http.getForEntity(path, String.class);
            assertThat(page.getBody()).contains("href=\"/app.css?v=4\"").doesNotContain("href=\"/app.css\"");
            assertThat(page.getHeaders().getCacheControl()).isEqualTo("no-cache");
        }
        assertThat(http.withBasicAuth("demo", "rescue-demo").getForObject("/console", String.class))
                .contains("href=\"/app.css?v=4\"");
        assertThat(http.getForEntity("/app.css?v=4", String.class).getHeaders().getCacheControl()).isEqualTo("no-cache");
    }
}
