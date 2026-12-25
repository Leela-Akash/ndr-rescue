package com.ndrrescue.console;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The "what happened in the TMS" panel of one demo chat, from this app's own records (no TMS call). Only
 * the event types listed here, which never carry an address or a number, and only since this chat began.
 */
@Component
public class DemoTimeline {

    private static final Set<String> SHOWN = Set.of("CONVERSATION_STARTED", "WRITE_RETRIED", "WRITE_VERIFIED",
            "WRITE_ALREADY_THERE", "WRITE_SUCCEEDED", "WRITE_UNKNOWN", "WRITE_FAILED", "WRITE_SUPERSEDED",
            "REMINDER_SENT", "TAKEOVER", "HANDBACK", "SHIPMENT_CLOSED", "ACTION_NOT_ALLOWED", "HANDLED",
            "PERSON_ASKED", "ADDRESS_NOT_CHANGED",
            "RETURN_UNSURE");

    public record Entry(String at, String text, String tone) {
    }

    private final JdbcClient db;

    DemoTimeline(JdbcClient db) {
        this.db = db;
    }

    public List<Entry> of(UUID chat) {
        List<ConsoleQueries.Event> events = db.sql("SELECT e.type, e.detail, e.at FROM events e "
                        + "JOIN conversations c ON c.key_hash = e.key_hash AND c.awb = e.awb "
                        + "WHERE c.id = ? AND c.source = 'WEB' AND e.at >= c.created_at ORDER BY e.id")
                .param(chat)
                .query(ConsoleQueries.Event.class)
                .list();
        return Timeline.of(events.stream().filter(event -> SHOWN.contains(event.type())).toList()).stream()
                .map(step -> new Entry(step.at(), step.text(), step.tone()))
                .toList();
    }
}
