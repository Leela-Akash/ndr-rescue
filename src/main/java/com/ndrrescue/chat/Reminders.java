package com.ndrrescue.chat;

import com.ndrrescue.tms.TmsClient;
import com.ndrrescue.tms.TmsException;
import com.ndrrescue.write.KeyVault;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * One reminder for a chat the customer never answered. Only chats that have somewhere to send it
 * (the feed and the demo page), never a grader's. The database is read only when a reminder could be
 * due, so that Neon can sleep.
 */
@Component
public class Reminders {

    private static final Logger log = LoggerFactory.getLogger(Reminders.class);

    private record Due(UUID id, String keyHash, String keyEnc, String awb, String lang) {
    }

    private static final String UNANSWERED = "source IN ('FEED', 'WEB') AND last_in_at IS NULL "
            + "AND reminded_at IS NULL AND NOT opted_out AND NOT taken_over "
            + "AND created_at > now() - interval '24 hours' "
            // A person handling any chat about the parcel silences them all.
            + "AND NOT EXISTS (SELECT 1 FROM conversations o WHERE o.key_hash = conversations.key_hash "
            + "AND o.awb = conversations.awb AND o.taken_over)";

    private final JdbcClient db;
    private final Duration feedAfter;
    private final Duration webAfter;
    /** When to look next. The epoch after a restart: something may have been waiting. */
    private final AtomicReference<Instant> next = new AtomicReference<>(Instant.EPOCH);

    private final TmsClient tms;
    private final KeyVault vault;

    Reminders(JdbcClient db, TmsClient tms, KeyVault vault, @Value("${app.reminder.feed-minutes:30}") long feedMinutes,
              @Value("${app.reminder.web-minutes:2}") long webMinutes) {
        this.db = db;
        this.tms = tms;
        this.vault = vault;
        this.feedAfter = Duration.ofMinutes(feedMinutes);
        this.webAfter = Duration.ofMinutes(webMinutes);
    }

    /** A chat has just been opened. */
    void opened(String source) {
        if (!source.equals("EVAL")) {
            Instant due = Instant.now().plus(source.equals("WEB") ? webAfter : feedAfter);
            noLaterThan(due);
        }
    }

    @Scheduled(fixedDelayString = "${app.reminder.every-ms:30000}")
    void tick() {
        sendDue(Instant.now());
    }

    public synchronized void sendDue(Instant now) {
        if (now.isBefore(next.get())) {
            return; // nothing can be due: leave the database alone
        }
        next.set(Instant.MAX); // a chat opened while we work brings this forward again
        var due = db.sql("SELECT id, key_hash, key_enc, awb, lang FROM conversations WHERE " + UNANSWERED
                        + " AND created_at <= CASE source WHEN 'WEB' THEN ?::timestamptz ELSE ?::timestamptz END")
                .params(now.minus(webAfter).toString(), now.minus(feedAfter).toString())
                .query(Due.class)
                .list();
        boolean unsure = false;
        for (Due chat : due) {
            try {
                TmsClient.inBackground(() -> send(chat));
            } catch (RuntimeException e) {
                if (e instanceof TmsException tmsError && tmsError.retryable()) {
                    unsure = true; // whether they opted out could not be checked: say nothing for now
                } else {
                    // It can never be checked, so it is never sent, and never asked about again.
                    log.warn("No reminder for conversation {}: {}", chat.id(), e.getClass().getSimpleName());
                    db.sql("UPDATE conversations SET reminded_at = now() WHERE id = ?").param(chat.id()).update();
                }
            }
        }
        noLaterThan(unsure ? now.plus(Duration.ofMinutes(5)) : nextDue());
    }

    private void noLaterThan(Instant when) {
        next.accumulateAndGet(when, (current, proposed) -> proposed.isBefore(current) ? proposed : current);
    }

    private void send(Due chat) {
        // They may have opted out somewhere this app never saw: the TMS knows.
        if (tms.shipment(vault.decrypt(chat.keyEnc()), chat.awb(), Instant.now().plus(Duration.ofSeconds(10)))
                .path("opted_out").asBoolean()) {
            db.sql("UPDATE conversations SET opted_out = true WHERE key_hash = ? AND awb = ?")
                    .params(chat.keyHash(), chat.awb())
                    .update();
            return;
        }
        // Claimed first, so it can never go out twice; the conditions are checked again in the same step.
        if (db.sql("UPDATE conversations SET reminded_at = now() WHERE id = ? AND " + UNANSWERED)
                .param(chat.id()).update() == 0) {
            return;
        }
        db.sql("INSERT INTO messages (conversation_id, direction, body) VALUES (?, 'OUT', ?)")
                .params(chat.id(), new Templates(Lang.valueOf(chat.lang())).reminder())
                .update();
        db.sql("INSERT INTO events (key_hash, awb, type, detail) VALUES (?, ?, 'REMINDER_SENT', 'no reply')")
                .params(chat.keyHash(), chat.awb())
                .update();
        log.info("Reminder sent for conversation {}", chat.id());
    }

    private Instant nextDue() {
        // -1 stands for "nothing is waiting".
        double seconds = db.sql("SELECT coalesce(extract(epoch FROM min(created_at + CASE source WHEN 'WEB' "
                        + "THEN make_interval(secs => ?) ELSE make_interval(secs => ?) END)), -1)::float8 "
                        + "FROM conversations WHERE " + UNANSWERED)
                .params((double) webAfter.toSeconds(), (double) feedAfter.toSeconds())
                .query(Double.class)
                .single();
        return seconds < 0 ? Instant.MAX : Instant.ofEpochMilli((long) (seconds * 1000));
    }
}
