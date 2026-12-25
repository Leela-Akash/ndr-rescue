package com.ndrrescue.console;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Everything the console reads, and its one note of its own: "handled". The TMS key columns are never selected. */
@Repository
public class ConsoleQueries {

    private static final String UNCONFIRMED = "EXISTS (SELECT 1 FROM decisions d WHERE d.conversation_id = c.id "
            + "AND d.status IN ('UNKNOWN', 'FAILED'))";

    /** Nobody answered the reminder. A demo visitor is watching, so a demo chat is queued much sooner. */
    private static final String SILENT = "(c.last_in_at IS NULL AND c.reminded_at < now() - "
            + "CASE c.source WHEN 'WEB' THEN interval '2 minutes' ELSE interval '30 minutes' END)";

    /**
     * What was really done for this chat, last. The chat's own note of it can be overwritten by the opt-out,
     * so after a STOP it is read from the confirmed decisions.
     */
    private static final String DONE = "COALESCE(NULLIF(c.done_kind, 'OPT_OUT'), (SELECT d.kind FROM decisions d "
            + "WHERE d.conversation_id = c.id AND d.status = 'SUCCEEDED' AND d.kind <> 'OPT_OUT' "
            + "ORDER BY d.updated_at DESC LIMIT 1))";

    /** Every kind of change the TMS confirmed for this chat, in the order they happened. */
    private static final String SAVED = "(SELECT string_agg(k.kind, ',' ORDER BY k.at) FROM (SELECT d.kind, "
            + "min(d.updated_at) AS at FROM decisions d WHERE d.conversation_id = c.id AND d.status = 'SUCCEEDED' "
            + "AND d.kind <> 'OPT_OUT' GROUP BY d.kind) k)";

    /** A failed or unconfirmed write, named with its state, so that a retry of the same one is not news. */
    private static final String BAD_WRITES = "FROM decisions d WHERE d.conversation_id = c.id "
            + "AND d.status IN ('FAILED', 'UNKNOWN')";

    /** The desk dealt with it, and no write has failed or gone unconfirmed since. */
    private static final String HANDLED = "(c.handled_at IS NOT NULL AND NOT EXISTS (SELECT 1 " + BAD_WRITES
            + " AND NOT (d.id || ':' || d.status = ANY(c.handled_writes))))";

    private static final String WROTE_SINCE = "(c.handled_at IS NOT NULL AND c.last_in_at > c.handled_at)";

    /** The same rule as DecisionService.closed: what the TMS showed us, or a return we made. */
    private static final String CLOSED = "(EXISTS (SELECT 1 FROM events e WHERE e.key_hash = c.key_hash "
            + "AND e.awb = c.awb AND e.type = 'SHIPMENT_CLOSED') OR EXISTS (SELECT 1 FROM decisions r "
            + "WHERE r.key_hash = c.key_hash AND r.awb = c.awb AND r.kind = 'RTO' AND r.status = 'SUCCEEDED'))";

    /** The customer corrected the saved address and no address has been saved since. */
    private static final String CORRECTION = "(EXISTS (SELECT 1 FROM events f WHERE f.key_hash = c.key_hash "
            + "AND f.awb = c.awb AND f.type = 'ADDRESS_NOT_CHANGED' AND f.detail = c.id::text AND NOT EXISTS "
            + "(SELECT 1 FROM events w WHERE w.key_hash = f.key_hash AND w.awb = f.awb AND w.id > f.id "
            + "AND w.type IN ('WRITE_SUCCEEDED', 'WRITE_ALREADY_THERE') AND w.detail = 'ADDRESS')) "
            + "AND NOT " + CLOSED + ")";

    /** One word per chat, the same everywhere: list, filter and queue. */
    private static final String STATUS = "CASE WHEN c.opted_out THEN 'OPTED_OUT' "
            + "WHEN c.taken_over THEN 'WITH_PERSON' "
            + "WHEN " + WROTE_SINCE + " THEN 'NEEDS_HUMAN' "
            + "WHEN c.needs_human OR " + UNCONFIRMED + " OR " + CORRECTION + " THEN CASE WHEN " + HANDLED
            + " THEN 'HANDLED' ELSE 'NEEDS_HUMAN' END "
            + "WHEN c.done_kind = 'RTO' THEN 'RETURNING' "
            + "WHEN c.done_kind IN ('REATTEMPT', 'ADDRESS', 'PAYMENT') THEN 'RESCUED' "
            + "WHEN " + SILENT + " THEN CASE WHEN " + HANDLED + " THEN 'HANDLED' ELSE 'NEEDS_HUMAN' END "
            + "ELSE 'OPEN' END";

    private static final String WHY = "CASE WHEN c.taken_over THEN 'With a person' "
            + "WHEN " + UNCONFIRMED + " THEN 'A change is not confirmed by the TMS' "
            + "WHEN c.asked_person_at > COALESCE(c.handled_at, '-infinity') THEN 'Customer asked for a person' "
            + "WHEN c.asked_person_at IS NOT NULL AND " + WROTE_SINCE
            + " THEN 'The customer wrote again after it was handled' "
            + "WHEN " + CORRECTION + " THEN 'Address correction: the saved address has not changed' "
            + "WHEN c.needs_human AND " + CLOSED + " THEN 'Parcel closed, no more changes' "
            + "WHEN c.needs_human AND EXISTS (SELECT 1 FROM events u WHERE u.key_hash = c.key_hash "
            + "AND u.awb = c.awb AND u.type = 'RETURN_UNSURE' AND u.detail = c.id::text) "
            + "THEN 'Return asked for but not confirmed' "
            + "WHEN c.needs_human THEN 'The brand does not allow the change' "
            + "WHEN " + WROTE_SINCE + " THEN 'The customer wrote again after it was handled' "
            + "ELSE 'No reply after the reminder' END";

    /**
     * Every chat with its status and its outcome (RESCUED, RETURNING or none). The cards and the status
     * filter both read the outcome from here, so they cannot disagree. A STOP does not undo what was done.
     */
    private static final String CHATS = "SELECT x.*, CASE WHEN status IN ('RESCUED', 'RETURNING') THEN status "
            + "WHEN status = 'OPTED_OUT' AND done = 'RTO' THEN 'RETURNING' "
            + "WHEN status = 'OPTED_OUT' AND NOT needs_human AND done IN ('REATTEMPT', 'ADDRESS', 'PAYMENT') "
            + "THEN 'RESCUED' END AS outcome "
            + "FROM (SELECT c.id, c.awb, c.brand, c.reason_code, c.lang, c.source, c.created_at, c.attempted_at, "
            + "c.last_in_at, c.needs_human, " + STATUS + " AS status, " + DONE + " AS done, " + SAVED + " AS saved, "
            + "(SELECT min(d.updated_at) FROM decisions d WHERE d.conversation_id = c.id "
            + "AND d.status = 'SUCCEEDED' AND d.kind <> 'OPT_OUT') AS resolved_at FROM conversations c) x";

    /** Fewer timed chats than this and a median would mislead. */
    private static final int ENOUGH_FOR_A_MEDIAN = 5;

    private static final DateTimeFormatter IST = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)
            .withZone(ZoneId.of("Asia/Kolkata"));

    record Row(UUID id, String awb, String brand, String reasonCode, String lang, String source, String status,
               Timestamp createdAt, String done, String saved, int total) {

        /** The status in words; after a STOP it still says what had been saved. */
        public String label() {
            String kinds = saved != null ? saved : done;
            if (!status.equals("OPTED_OUT") || kinds == null) {
                return Labels.status(status);
            }
            return Labels.status(status) + " · "
                    + Arrays.stream(kinds.split(",")).map(Labels::done).collect(Collectors.joining(", "));
        }

        public String started() {
            return IST.format(createdAt.toInstant());
        }
    }

    /** total is how many chats have this status, not only those shown. */
    record Waiting(UUID id, String awb, String brand, String lang, String source, String why, String status,
                   Timestamp createdAt, int total) {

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
        return db.sql("SELECT y.*, count(*) OVER () AS total FROM (" + CHATS + ") y "
                        + "WHERE (? = '' OR status = ? OR outcome = ?) AND (? = '' OR reason_code = ?) "
                        + "AND (? = '' OR lang = ?) AND (? = '' OR source = ?) "
                        + "AND (? = '' OR position(lower(?) IN lower(awb)) > 0 OR position(lower(?) IN lower(brand)) > 0) "
                        + "ORDER BY created_at DESC LIMIT 200")
                .params(status, status, status, reason, reason, lang, lang, source, source, search, search, search)
                .query(Row.class)
                .list();
    }

    /** The newest five nobody has picked up, then the newest few that a person has. */
    List<Waiting> queue() {
        return db.sql("SELECT * FROM (SELECT x.*, count(*) OVER (PARTITION BY status) AS total, "
                        + "row_number() OVER (PARTITION BY status ORDER BY created_at DESC) AS place "
                        + "FROM (SELECT c.id, c.awb, c.brand, c.lang, c.source, " + WHY + " AS why, c.created_at, "
                        + STATUS + " AS status FROM conversations c) x "
                        + "WHERE status IN ('NEEDS_HUMAN', 'WITH_PERSON')) y "
                        + "WHERE place <= CASE status WHEN 'NEEDS_HUMAN' THEN 5 ELSE 3 END ORDER BY status, place")
                .query(Waiting.class)
                .list();
    }

    Optional<Row> find(UUID id) {
        return db.sql("SELECT y.*, 1 AS total FROM (" + CHATS + ") y WHERE id = ?")
                .param(id)
                .query(Row.class)
                .optional();
    }

    boolean closed(UUID id) {
        return db.sql("SELECT " + CLOSED + " FROM conversations c WHERE c.id = ?")
                .param(id)
                .query(Boolean.class)
                .single();
    }

    /** The database's time in milliseconds: what a page showed is measured on the same clock as messages. */
    long now() {
        return db.sql("SELECT (extract(epoch FROM clock_timestamp()) * 1000)::bigint + 1").query(Long.class).single();
    }

    /**
     * Takes a waiting chat off the queue and notes it on the timeline. Nothing is sent and the agent is not
     * woken. seen is when the clicked page was made: a message newer than that keeps the chat waiting.
     */
    void markHandled(UUID id, long seen) {
        String shown = "COALESCE(to_timestamp(NULLIF(?, 0) / 1000.0), now())";
        int changed = db.sql("UPDATE conversations c SET handled_at = LEAST(now(), " + shown + "), "
                        + "handled_writes = ARRAY(SELECT d.id || ':' || d.status " + BAD_WRITES + ") "
                        + "WHERE c.id = ? AND (" + STATUS + ") = 'NEEDS_HUMAN' "
                        + "AND (c.last_in_at IS NULL OR c.last_in_at <= " + shown + ")")
                .params(seen, id, seen)
                .update();
        if (changed == 1) {
            db.sql("INSERT INTO events (key_hash, awb, type, detail) "
                            + "SELECT key_hash, awb, 'HANDLED', 'ops desk' FROM conversations WHERE id = ?")
                    .param(id)
                    .update();
        }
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
        return db.sql("WITH s AS (SELECT * FROM (" + CHATS + ") y WHERE (? = '' OR source = ?)) "
                        + "SELECT count(*) AS contacted, count(last_in_at) AS replied, "
                        + "count(*) FILTER (WHERE outcome = 'RESCUED') AS rescued, "
                        + "count(*) FILTER (WHERE outcome = 'RETURNING') AS returning, "
                        + "count(*) FILTER (WHERE status = 'OPTED_OUT') AS opted_out, "
                        + "count(*) FILTER (WHERE status = 'NEEDS_HUMAN') AS needs_human, "
                        // Demo and feed chats only: a script on the test API answers itself in milliseconds.
                        + "CASE WHEN count(resolved_at) FILTER (WHERE source <> 'EVAL') >= " + ENOUGH_FOR_A_MEDIAN
                        + " THEN (percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM resolved_at - created_at)) "
                        + "FILTER (WHERE source <> 'EVAL') / 60)::float8 END AS minutes_to_resolve, "
                        + "count(*) FILTER (WHERE source = 'FEED' AND attempted_at IS NOT NULL) AS feed_contacts, "
                        + "count(*) FILTER (WHERE source = 'FEED' AND created_at <= attempted_at + interval '30 minutes') "
                        + "AS feed_in_time FROM s")
                .params(source, source)
                .query(Metrics.class)
                .single();
    }
}
