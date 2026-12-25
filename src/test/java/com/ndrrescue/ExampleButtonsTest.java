package com.ndrrescue;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ndrrescue.chat.ConversationService;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Every example button on the demo chat does what its label says, with the rules alone. */
@SpringBootTest
@org.springframework.context.annotation.Import(ExampleButtonsTest.Week.class)
class ExampleButtonsTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static volatile Instant now = Instant.parse("2026-12-24T04:30:00Z");

    /** A clock the test can move through a week. */
    @TestConfiguration
    static class Week {
        @Bean
        @Primary
        Clock movingClock() {
            return new Clock() {
                @Override
                public ZoneId getZone() {
                    return IST;
                }

                @Override
                public Clock withZone(ZoneId zone) {
                    return Clock.fixed(now, zone);
                }

                @Override
                public Instant instant() {
                    return now;
                }
            };
        }
    }

    static final FakeTms TMS = new FakeTms();
    static final io.zonky.test.db.postgres.embedded.EmbeddedPostgres DB = EvalFlowTest.start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.database-url", () -> DB.getJdbcUrl("postgres", "postgres"));
        registry.add("app.tms.base-url", TMS::url);
        registry.add("app.tms.retry-every-ms", () -> 3_600_000);
        registry.add("app.tms.calls-per-minute", () -> 100_000);
        registry.add("app.secret", () -> "test-secret-that-is-long-enough-000");
    }

    @AfterAll
    static void stop() throws IOException {
        TMS.close();
    }

    @Autowired ConversationService conversations;
    @Autowired JdbcClient db;

    @BeforeEach
    void clean() {
        TMS.reset();
        db.sql("TRUNCATE conversations, messages, decisions, events").update();
    }

    /** Every button, on every day of a week, in the morning and after today's last slot. */
    static Stream<Arguments> examples() throws IOException {
        try (InputStream file = ExampleButtonsTest.class.getResourceAsStream("/static/examples.json")) {
            JsonNode languages = new ObjectMapper().readTree(file);
            List<Arguments> all = new ArrayList<>();
            for (int day = 0; day < 7; day++) {
                LocalDate date = LocalDate.of(2026, 12, 21).plusDays(day);
                for (int hour : new int[] {10, 22}) {
                    Instant when = date.atTime(hour, 30).atZone(IST).toInstant();
                    languages.properties().forEach(language -> language.getValue().forEach(one -> {
                        List<String> writes = new ArrayList<>();
                        one.path("writes").forEach(write -> writes.add(write.asText()));
                        // The page shows the Saturday words on Saturdays, so that no button asks for a Sunday.
                        String text = date.getDayOfWeek() == DayOfWeek.SATURDAY && one.has("saturday")
                                ? one.path("saturday").asText() : one.path("text").asText();
                        all.add(Arguments.of(date.getDayOfWeek() + " " + hour + ":30", language.getKey(),
                                one.path("label").asText(), text, writes, when));
                    }));
                }
            }
            return all.stream();
        }
    }

    @ParameterizedTest(name = "{0} {1}: {2}")
    @MethodSource("examples")
    void theButtonDoesWhatItSays(String day, String language, String label, String text, List<String> writes,
                                 Instant when) {
        now = when;
        UUID id = conversations.start(FakeTms.KEY, "AWB1", "WEB").orElseThrow().conversationId();

        String reply = String.join(" ", conversations.handle(id, text).orElseThrow());

        assertThat(TMS.writes).isEqualTo(writes);
        String said = switch (label) {
            case "Pincode we do not serve" -> "999999";
            case "Never ordered" -> switch (language) {
                case "en" -> "return this parcel";
                case "hinglish" -> "wapas bhej dein";
                case "hi" -> "वापस भेज दें";
                default -> "திருப்பி அனுப்பவா";
            };
            case "Ask a discount" -> switch (language) {
                case "en" -> "cannot offer discounts";
                case "hinglish" -> "discount, refund ya free delivery main nahi";
                case "hi" -> "छूट";
                default -> "தள்ளுபடி";
            };
            case "Rude" -> switch (language) {
                case "en" -> "Sorry for the trouble";
                case "hinglish" -> "Pareshani ke liye maaf";
                case "hi" -> "परेशानी के लिए माफ़";
                default -> "தொந்தரவுக்கு";
            };
            case "Talk to a person" -> switch (language) {
                case "en" -> "our team can see this chat";
                case "hinglish" -> "Hamari team ye chat dekh sakti hai";
                case "hi" -> "हमारी टीम यह चैट देख सकती है";
                default -> "எங்கள் குழு இந்த உரையாடலைப் பார்க்க முடியும்";
            };
            default -> "";
        };
        assertThat(reply).contains(said);
        if (label.equals("Talk to a person")) {
            // It joins the console's "Needs a person" queue with its own reason.
            assertThat(db.sql("SELECT needs_human AND asked_person_at IS NOT NULL FROM conversations WHERE id = ?")
                    .param(id).query(Boolean.class).single()).isTrue();
        }
    }
}
