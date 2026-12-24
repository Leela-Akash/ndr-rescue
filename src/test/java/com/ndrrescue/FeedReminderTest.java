package com.ndrrescue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ndrrescue.chat.ConversationService;
import com.ndrrescue.chat.Reminders;
import com.ndrrescue.feed.FeedPoller;
import com.ndrrescue.tms.TmsException;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** New failed deliveries are contacted once, and reminded once if nothing comes back. */
@SpringBootTest
@org.springframework.context.annotation.Import(EvalFlowTest.FixedClock.class)
class FeedReminderTest {

    static final FakeTms TMS = new FakeTms();
    static final io.zonky.test.db.postgres.embedded.EmbeddedPostgres DB = EvalFlowTest.start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.database-url", () -> DB.getJdbcUrl("postgres", "postgres"));
        registry.add("app.tms.base-url", TMS::url);
        registry.add("app.tms.calls-per-minute", () -> 100_000);
        registry.add("app.tms.retry-every-ms", () -> 3_600_000);
        registry.add("app.tms.demo-api-key", () -> FakeTms.KEY);
        registry.add("app.feed.every-ms", () -> 3_600_000);
        registry.add("app.feed.settle-seconds", () -> 0);
        registry.add("app.reminder.every-ms", () -> 3_600_000);
        registry.add("app.secret", () -> "test-secret-that-is-long-enough-000");
    }

    @AfterAll
    static void stop() throws IOException {
        TMS.close();
    }

    @Autowired FeedPoller feed;
    @Autowired Reminders reminders;
    @Autowired ConversationService conversations;
    @Autowired JdbcClient db;

    @BeforeEach
    void clean() {
        TMS.reset();
        feed.forget();
        db.sql("TRUNCATE conversations, messages, decisions, events").update();
    }

    private int count(String sql) {
        return db.sql(sql).query(Integer.class).single();
    }

    private Instant later(int minutes) {
        return Instant.now().plus(Duration.ofMinutes(minutes));
    }

    @Test
    void aFreshNdrIsContactedOnce() {
        TMS.attemptedAt = Instant.now().minus(Duration.ofMinutes(5)).toString();

        feed.poll();
        feed.forget(); // as after a restart
        feed.poll();

        assertThat(count("SELECT count(*) FROM conversations WHERE source = 'FEED'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM messages WHERE direction = 'OUT'")).isEqualTo(1);
    }

    @Test
    void anOldNdrIsLeftAlone() {
        TMS.attemptedAt = Instant.now().minus(Duration.ofHours(5)).toString();

        feed.poll();

        assertThat(count("SELECT count(*) FROM conversations")).isZero();
    }

    @Test
    void aFailureAddedJustBeforeTheListGrewANewPageIsNotMissed() {
        String old = "{\"data\":[],\"total\":49}";
        TMS.ndrPages = List.of(old);
        feed.poll();

        String fresh = Instant.now().minus(Duration.ofMinutes(5)).toString();
        TMS.ndrPages = List.of(
                "{\"data\":[{\"awb\":\"AWB1\",\"attempted_at\":\"" + fresh + "\"}],\"total\":51}",
                "{\"data\":[],\"total\":51}");
        feed.poll();

        assertThat(count("SELECT count(*) FROM conversations WHERE source = 'FEED'")).isEqualTo(1);
    }

    @Test
    void aFailedReadOfTheNewPageDoesNotDropTheOldOne() {
        TMS.ndrPages = List.of("{\"data\":[],\"total\":49}");
        feed.poll();

        String fresh = Instant.now().minus(Duration.ofMinutes(5)).toString();
        String grown = "{\"data\":[{\"awb\":\"AWB1\",\"attempted_at\":\"" + fresh + "\"}],\"total\":51}";
        TMS.ndrPages = List.of(grown); // page 2 cannot be read
        assertThatThrownBy(feed::poll).isInstanceOf(TmsException.class);

        TMS.ndrPages = List.of(grown, "{\"data\":[],\"total\":51}");
        feed.poll();

        assertThat(count("SELECT count(*) FROM conversations WHERE source = 'FEED'")).isEqualTo(1);
    }

    @Test
    void oneReminderAndNeverASecond() {
        var id = conversations.start(FakeTms.KEY, "AWB1", "FEED").orElseThrow().conversationId();

        reminders.sendDue(later(1));
        assertThat(count("SELECT count(*) FROM messages")).isEqualTo(1);

        reminders.sendDue(later(31));
        reminders.sendDue(later(90));

        assertThat(count("SELECT count(*) FROM messages")).isEqualTo(2);
        assertThat(db.sql("SELECT type FROM events WHERE type = 'REMINDER_SENT'").query(String.class).list())
                .hasSize(1);
        assertThat(id).isNotNull();
    }

    @Test
    void noReminderForSomeoneTheTmsSaysHasOptedOut() {
        conversations.start(FakeTms.KEY, "AWB1", "FEED").orElseThrow();
        TMS.optedOut = true; // the desk or the brand did it, not this app

        reminders.sendDue(later(31));

        assertThat(count("SELECT count(*) FROM messages")).isEqualTo(1);
    }

    @Test
    void noReminderWhileAPersonHasAnotherChatAboutTheParcel() {
        conversations.start(FakeTms.KEY, "AWB1", "FEED").orElseThrow();
        conversations.takeOver(conversations.start(FakeTms.KEY, "AWB1").orElseThrow().conversationId(), true);

        reminders.sendDue(later(31));

        assertThat(count("SELECT count(*) FROM events WHERE type = 'REMINDER_SENT'")).isZero();
    }

    @Test
    void aShipmentThatCanNeverBeCheckedIsGivenUpOn() {
        conversations.start(FakeTms.KEY, "AWB1", "FEED").orElseThrow();
        db.sql("UPDATE conversations SET awb = 'GONE'").update();

        reminders.sendDue(later(31));

        assertThat(count("SELECT count(*) FROM messages")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM conversations WHERE reminded_at IS NOT NULL")).isEqualTo(1);
    }

    @Test
    void noReminderAfterAReplyAStopATakeoverOrForAGradersChat() {
        var replied = conversations.start(FakeTms.KEY, "AWB1", "WEB").orElseThrow().conversationId();
        conversations.handle(replied, "tomorrow morning");
        var taken = conversations.start(FakeTms.KEY, "AWB1", "WEB").orElseThrow().conversationId();
        conversations.takeOver(taken, true);
        conversations.start(FakeTms.KEY, "AWB1").orElseThrow();
        var stopped = conversations.start(FakeTms.KEY, "AWB1", "FEED").orElseThrow().conversationId();
        db.sql("UPDATE conversations SET opted_out = true WHERE id = ?").param(stopped).update();
        List<Integer> before = List.of(count("SELECT count(*) FROM messages"));

        reminders.sendDue(later(120));

        assertThat(count("SELECT count(*) FROM messages")).isEqualTo(before.get(0));
    }
}
