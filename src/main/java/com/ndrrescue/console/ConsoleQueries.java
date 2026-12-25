package com.ndrrescue.console;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Everything the console reads. The TMS key columns are never selected. */
@Repository
public class ConsoleQueries {

    private static final String UNCONFIRMED = "EXISTS (SELECT 1 FROM decisions d WHERE d.conversation_id = c.id "
            + "AND d.status IN ('UNKNOWN', 'FAILED'))";

    /** Nobody answered the reminder. A demo visitor is watching, so a demo chat is queued much sooner. */
    private static final String SILENT = "(c.last_in_at IS NULL AND c.reminded_at < now() - "
            + "CASE c.source WHEN 'WEB' THEN interval '2 minutes' ELSE interval '30 minutes' END)";

    /**
     * What was really done for this chat. The chat's own note of it can be overwritten by the opt-out, so
     * after a STOP it is read from the confirmed decisions.
     */
    private static final String DONE = "COALESCE(NULLIF(c.done_kind, 'OPT_OUT'), (SELECT d.kind FROM decisions d "
            + "WHERE d.conversation_id = c.id AND d.status = 'SUCCEEDED' AND d.kind <> 'OPT_OUT' "
            + "ORDER BY d.updated_at DESC LIMIT 1))";

    /** One word per chat, the same everywhere: list, filter and queue. */
    private static final String STATUS = "CASE WHEN c.opted_out THEN 'OPTED_OUT' "
            + "WHEN c.taken_over OR c.needs_human OR " + UNCONFIRMED + " THEN 'NEEDS_HUMAN' "
            + "WHEN c.done_kind = 'RTO' THEN 'RETURNING' "
            + "WHEN c.done_kind IN ('REATTEMPT', 'ADDRESS', 'PAYMENT') THEN 'RESCUED' "
            + "WHEN " + SILENT + " THEN 'NEEDS_HUMAN' "
            + "ELSE 'OPEN' END";

    private static final String WHY = "CASE WHEN c.taken_over THEN 'A person has taken over' "
            + "WHEN " + UNCONFIRMED + " THEN 'A change is not confirmed by the TMS' "
            + "WHEN c.needs_human THEN 'Parcel closed, or the brand does not allow the change' "
            + "ELSE 'No reply after the reminder' END";

    private static final DateTimeFormatter IST = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)
            .withZone(ZoneId.of("Asia/Kolkata"));

    record Row(UUID id, String awb, String brand, String reasonCode, String lang, String source, String status,
               Timestamp createdAt, String done) {

        /** The status in words; after a STOP it still says what had been saved. */
        public String label() {
            return status.equals("OPTED_OUT") && done != null
                    ? Labels.status(status) + " · " + Labels.done(done)
                    : Labels.status(status);
        }

        public String started() {
            return IST.format(createdAt.toInstant());
        }
    }

    record Waiting(UUID id, String awb, String brand, String lang, String source, String why, Timestamp createdAt,
                   int total) {

        /** How long ago the chat began, in the largest whole unit. */
        public String age() {
            Duration age = Duration.between(createdAt.toInstant(), Instant.now());
            return age.toHours() >= 48 ? age.toDays() + " days"
                    : age.toMinutes() >= 120 ? age.toHours() + " h"
                    : Math.max(0, age.toMinutes()) + " min";
        }
    }

    record Line(String direction, String body, boolean byOps, Timestamp at) {

        public String time() {
            return IST.format(at.toInstant());
        }
    }

    record Event(String type, String detail, Timestamp at) {
    }

    /** minutesToResolve is the median, the client's success measure. */
    public record Metrics(int contacted, int replied, int rescued, int returning, int optedOut, int needsHuman,
                   Double minutesToResolve, int feedContacts, int feedInTime) {

        /** The customer got an outcome: rescued or sent back. */
        public int resolved() {
            return rescued + returning;
        }

        public int rescuedPercent() {
            return contacted == 0 ? 0 : Math.round(100f * rescued / contacted);
        }

        /** Null until the feed has contacted someone. */
        public Integer reachedPercent() {
            return feedContacts == 0 ? null : Math.round(100f * feedInTime / feedContacts);
        }
    }

    private final JdbcClient db;

    ConsoleQueries(JdbcClient db) {
        this.db = db;
    }

    /** Search looks at the shipment number and the brand only: never at anything a customer wrote. */
    List<Row> list(String status, String reason, String lang, String source, String search) {
        return db.sql("SELECT * FROM (SELECT c.id, c.awb, c.brand, c.reason_code, c.lang, c.source, " + STATUS
                        + " AS status, c.created_at, " + DONE + " AS done FROM conversations c) x "
                        + "WHERE (? = '' OR status = ?) AND (? = '' OR reason_code = ?) AND (? = '' OR lang = ?) "
                        + "AND (? = '' OR source = ?) "
                        + "AND (? = '' OR position(lower(?) IN lower(awb)) > 0 OR position(lower(?) IN lower(brand)) > 0) "
                        + "ORDER BY created_at DESC LIMIT 200")
                .params(status, status, reason, reason, lang, lang, source, source, search, search, search)
                .query(Row.class)
                .list();
    }

    /** The chats a person should open, newest first, so that old silent ones cannot hide a new one. */
    List<Waiting> queue() {
        return db.sql("SELECT *, count(*) OVER () AS total FROM (SELECT c.id, c.awb, c.brand, c.lang, c.source, "
                        + WHY + " AS why, c.created_at, " + STATUS + " AS status FROM conversations c) x "
                        + "WHERE status = 'NEEDS_HUMAN' ORDER BY created_at DESC LIMIT 8")
                .query(Waiting.class)
                .list();
    }

    Optional<Row> find(UUID id) {
        return db.sql("SELECT c.id, c.awb, c.brand, c.reason_code, c.lang, c.source, " + STATUS
                        + " AS status, c.created_at, " + DONE + " AS done FROM conversations c WHERE c.id = ?")
                .param(id)
                .query(Row.class)
                .optional();
    }

    List<Line> messages(UUID id) {
        return db.sql("SELECT direction, body, by_ops, at FROM messages WHERE conversation_id = ? ORDER BY id")
                .param(id)
                .query(Line.class)
                .list();
    }

    /** The shipment's timeline as this app saw it, from every chat about it. */
    List<Event> events(UUID id) {
        return db.sql("SELECT e.type, e.detail, e.at FROM events e JOIN conversations c "
                        + "ON c.key_hash = e.key_hash AND c.awb = e.awb WHERE c.id = ? ORDER BY e.id")
                .param(id)
                .query(Event.class)
                .list();
    }

    int modelProblems() {
        return db.sql("SELECT count(*) FROM events WHERE type = 'MODEL_FAILED' AND at > now() - interval '24 hours'")
                .query(Integer.class)
                .single();
    }

    /** source is empty for every chat, or EVAL, WEB or FEED. */
    Metrics metrics(String source) {
        return db.sql("WITH s AS (SELECT c.source, c.created_at, c.attempted_at, c.last_in_at, " + STATUS
                        + " AS status, c.needs_human, " + DONE + " AS done, (SELECT min(d.updated_at) FROM decisions d WHERE d.conversation_id = c.id "
                        + " AND d.status = 'SUCCEEDED' AND d.kind <> 'OPT_OUT') AS resolved_at FROM conversations c "
                        + "WHERE (? = '' OR c.source = ?)) "
                        + "SELECT count(*) AS contacted, count(last_in_at) AS replied, "
                        + "count(*) FILTER (WHERE status = 'RESCUED' OR (status = 'OPTED_OUT' AND NOT needs_human "
                        + "AND done IN ('REATTEMPT', 'ADDRESS', 'PAYMENT'))) AS rescued, "
                        + "count(*) FILTER (WHERE status = 'RETURNING' OR (status = 'OPTED_OUT' AND done = 'RTO')) AS returning, "
                        + "count(*) FILTER (WHERE status = 'OPTED_OUT') AS opted_out, "
                        + "count(*) FILTER (WHERE status = 'NEEDS_HUMAN') AS needs_human, "
                        + "(percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM resolved_at - created_at)) "
                        + "/ 60)::float8 AS minutes_to_resolve, "
                        + "count(*) FILTER (WHERE source = 'FEED' AND attempted_at IS NOT NULL) AS feed_contacts, "
                        + "count(*) FILTER (WHERE source = 'FEED' AND created_at <= attempted_at + interval '30 minutes') "
                        + "AS feed_in_time FROM s")
                .params(source, source)
                .query(Metrics.class)
                .single();
    }
}
