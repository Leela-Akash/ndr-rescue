package com.ndrrescue;

import static org.assertj.core.api.Assertions.assertThat;

import com.ndrrescue.chat.ConversationService;
import com.ndrrescue.llm.Classifier;
import com.ndrrescue.llm.Label;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** A STOP that only the model can read is not lost beside a request for a person. */
@SpringBootTest
@Import({EvalFlowTest.FixedClock.class, PersonStopTest.SaysStop.class})
class PersonStopTest {

    static final FakeTms TMS = new FakeTms();
    static final io.zonky.test.db.postgres.embedded.EmbeddedPostgres DB = EvalFlowTest.start();

    @TestConfiguration
    static class SaysStop {
        @Bean
        @Primary
        Classifier stopReader() {
            return text -> Optional.of(new Label(List.of(Label.Intent.STOP_MESSAGES), null, null, null));
        }
    }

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

    @Autowired ConversationService conversations;

    @Test
    void theModelStillSeesAMessageAboutMessages() {
        UUID id = conversations.start(FakeTms.KEY, "AWB1", "WEB").orElseThrow().conversationId();

        assertThat(conversations.handle(id, "I want to talk to a person instead of these messages").orElseThrow())
                .singleElement().asString().contains("opted out");
    }
}
