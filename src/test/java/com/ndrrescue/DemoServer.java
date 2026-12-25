package com.ndrrescue;

import com.ndrrescue.chat.ConversationService;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The app on this PC with made-up shipments (every one named DEMO-...), a fake TMS and a throwaway
 * database, for looking at the screens: http://localhost:18080, console login demo / rescue-demo.
 *   mvn test -Dtest=DemoServer -Ddemo.minutes=60
 */
@EnabledIfSystemProperty(named = "demo.minutes", matches = "\\d+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class DemoServer {

    static final FakeTms TMS = new FakeTms();
    static final io.zonky.test.db.postgres.embedded.EmbeddedPostgres DB = EvalFlowTest.start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("server.port", () -> 18_080);
        registry.add("app.database-url", () -> DB.getJdbcUrl("postgres", "postgres"));
        registry.add("app.tms.base-url", TMS::url);
        registry.add("app.tms.demo-api-key", () -> FakeTms.KEY);
        registry.add("app.tms.calls-per-minute", () -> 100_000);
        registry.add("app.feed.every-ms", () -> 3_600_000);
        registry.add("app.secret", () -> "test-secret-that-is-long-enough-000");
        registry.add("app.console.password", () -> "local-only-password");
    }

    @Autowired ConversationService conversations;
    @Autowired JdbcClient db;

    private int number = 1000;
    /** The first chat loses the TMS's answer to its write, to show how a retry looks. */
    private boolean lostAnswer = true;

    private UUID chat(String source, String brand, String reason, int minutesAgo, String... says) {
        TMS.reset();
        TMS.reason(reason);
        TMS.attemptedAt = Instant.now().minusSeconds((minutesAgo + 6L) * 60).toString();
        UUID id = conversations.start(FakeTms.KEY, "AWB1", source).orElseThrow().conversationId();
        if (lostAnswer) {
            TMS.fail(FakeTms.Fault.DROP_AFTER_COMMIT, 1);
            lostAnswer = false;
        }
        for (String text : says) {
            conversations.handle(id, text);
        }
        return id;
    }

    /** Gives the chat its own made-up number and age; the fake TMS only knows one shipment. */
    private void file(UUID id, String brand, int minutesAgo) {
        String awb = "DEMO-" + ++number;
        for (String table : new String[] {"decisions", "events"}) {
            db.sql("UPDATE " + table + " SET awb = ? WHERE (key_hash, awb) IN "
                    + "(SELECT key_hash, awb FROM conversations WHERE id = ?)").params(awb, id).update();
        }
        db.sql("UPDATE conversations SET awb = ?, brand = ?, created_at = now() - make_interval(mins => ?) "
                + "WHERE id = ?").params(awb, brand, minutesAgo, id).update();
        db.sql("UPDATE decisions SET updated_at = now() - make_interval(mins => ?) WHERE conversation_id = ?")
                .params(Math.max(0, minutesAgo - 2), id).update();
    }

    private void seed() {
        file(chat("FEED", "Plum", "CUSTOMER_NOT_REACHABLE", 52, "tomorrow evening"), "Plum", 52);
        file(chat("FEED", "Wakefit", "COD_NOT_READY", 41, "online pay kar sakte hain? link bhej do"), "Wakefit", 41);
        file(chat("FEED", "Mamaearth", "ADDRESS_ISSUE", 33, "new address Flat 9, Sea View, near City Mall, 600020"),
                "Mamaearth", 33);
        file(chat("WEB", "boAt", "CUSTOMER_REFUSED", 27, "I never ordered this", "yes"), "boAt", 27);
        file(chat("FEED", "Lenskart Lite", "FUTURE_DELIVERY_REQUESTED", 19, "कल शाम को भेज दीजिए"),
                "Lenskart Lite", 19);
        file(chat("EVAL", "Plum", "CUSTOMER_NOT_REACHABLE", 14, "STOP"), "Plum", 14);
        UUID taken = chat("WEB", "Wakefit", "CUSTOMER_NOT_REACHABLE", 9, "where is my parcel?");
        conversations.takeOver(taken, true);
        conversations.opsReply(taken, "Hello, this is the desk. We are checking with the courier.");
        file(taken, "Wakefit", 9);
        UUID silent = chat("WEB", "Mamaearth", "CUSTOMER_NOT_REACHABLE", 7);
        db.sql("UPDATE conversations SET reminded_at = now() - interval '4 minutes' WHERE id = ?").param(silent).update();
        file(silent, "Mamaearth", 7);
        file(chat("WEB", "Plum", "CUSTOMER_NOT_REACHABLE", 5, "call centre se baat karni hai"), "Plum", 5);
        file(chat("FEED", "boAt", "CUSTOMER_NOT_REACHABLE", 3, "நாளை காலை அனுப்புங்கள்"), "boAt", 3);
        TMS.reset();
    }

    @Test
    void serve() throws InterruptedException {
        seed();
        System.out.println("DEMO READY on http://localhost:18080");
        Thread.sleep(Long.getLong("demo.minutes") * 60_000);
    }
}
