package com.ndrrescue.console;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Everything the console reads. The TMS key columns are never selected. */
@Repository
public class ConsoleQueries {

    /** One word per chat, the same everywhere: list, filter and metrics. */
    private static final String STATUS = """
            CASE WHEN c.opted_out THEN 'OPTED_OUT'
                 WHEN c.taken_over OR c.needs_human OR EXISTS (SELECT 1 FROM decisions d WHERE d.conversation_id = c.id
                                              AND d.status IN ('UNKNOWN', 'FAILED')) THEN 'NEEDS_HUMAN'
                 WHEN c.done_kind = 'RTO' THEN 'RETURNING'
                 WHEN c.done_kind IN ('REATTEMPT', 'ADDRESS', 'PAYMENT') THEN 'RESCUED'
                 WHEN c.last_in_at IS NULL AND c.reminded_at < now() - interval '30 minutes' THEN 'NEEDS_HUMAN'
                 ELSE 'OPEN' END""";

    record Row(UUID id, String awb, String brand, String reasonCode, String lang, String source, String status,
               Timestamp createdAt) {
    }

    record Line(String direction, String body, boolean byOps, Timestamp at) {
    }

    record Event(String type, String detail, Timestamp at) {
    }

    public record Metrics(int contacted, int replied, int rescued, int returning, int optedOut, int needsHuman,
                   Double minutesToResolve) {

        /** The customer got an outcome: rescued or sent back. */
        public int resolved() {
            return rescued + returning;
        }

        public int rescuedPercent() {
            return contacted == 0 ? 0 : Math.round(100f * rescued / contacted);
        }
    }

    private final JdbcClient db;

    ConsoleQueries(JdbcClient db) {
        this.db = db;
    }

    List<Row> list(String status, String reason, String lang) {
        return db.sql("SELECT * FROM (SELECT c.id, c.awb, c.brand, c.reason_code, c.lang, c.source, " + STATUS
                        + " AS status, c.created_at FROM conversations c) x "
                        + "WHERE (? = '' OR status = ?) AND (? = '' OR reason_code = ?) AND (? = '' OR lang = ?) "
                        + "ORDER BY created_at DESC LIMIT 200")
                .params(status, status, reason, reason, lang, lang)
                .query(Row.class)
                .list();
    }

    Optional<Row> find(UUID id) {
        return db.sql("SELECT c.id, c.awb, c.brand, c.reason_code, c.lang, c.source, " + STATUS
                        + " AS status, c.created_at FROM conversations c WHERE c.id = ?")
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

    Metrics metrics() {
        return db.sql("WITH s AS (SELECT c.id, c.created_at, c.last_in_at, " + STATUS + " AS status, "
                        + "(SELECT min(d.updated_at) FROM decisions d WHERE d.conversation_id = c.id "
                        + " AND d.status = 'SUCCEEDED' AND d.kind <> 'OPT_OUT') AS resolved_at FROM conversations c) "
                        + "SELECT count(*) AS contacted, count(last_in_at) AS replied, "
                        + "count(*) FILTER (WHERE status = 'RESCUED') AS rescued, "
                        + "count(*) FILTER (WHERE status = 'RETURNING') AS returning, "
                        + "count(*) FILTER (WHERE status = 'OPTED_OUT') AS opted_out, "
                        + "count(*) FILTER (WHERE status = 'NEEDS_HUMAN') AS needs_human, "
                        + "(avg(extract(epoch FROM resolved_at - created_at)) / 60)::float8 AS minutes_to_resolve "
                        + "FROM s")
                .query(Metrics.class)
                .single();
    }
}
