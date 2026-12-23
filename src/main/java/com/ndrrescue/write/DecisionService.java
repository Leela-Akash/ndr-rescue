package com.ndrrescue.write;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ndrrescue.tms.TmsClient;
import com.ndrrescue.tms.TmsException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Writes one customer decision to the TMS exactly once.
 * The decision is saved, with its key and exact body, BEFORE the call. Whatever goes wrong after
 * that (lost response, 500, restart) we can replay the same request safely.
 */
@Service
public class DecisionService {

    public enum Result { BOOKED, UNCONFIRMED, REJECTED, OPTED_OUT }

    private static final Logger log = LoggerFactory.getLogger(DecisionService.class);

    private record Decision(UUID id, UUID conversationId, String keyHash, String keyEnc, String awb, String body) {
    }

    private final JdbcClient db;
    private final TmsClient tms;
    private final KeyVault vault;
    private final ObjectMapper json;
    /** Set when a write is left open, so the retry job touches the database only then. */
    private final AtomicBoolean retryNeeded = new AtomicBoolean();

    DecisionService(JdbcClient db, TmsClient tms, KeyVault vault, ObjectMapper json) {
        this.db = db;
        this.tms = tms;
        this.vault = vault;
        this.json = json;
    }

    public Result reattempt(UUID conversationId, String apiKey, String awb, LocalDate date, String slot,
                            Instant deadline) {
        String keyHash = vault.hash(apiKey);
        // An older unfinished write must be settled first, or its retry could undo this one.
        for (Decision older : unsettled(keyHash, awb)) {
            if (send(older, apiKey, deadline) == Result.UNCONFIRMED) {
                return Result.UNCONFIRMED;
            }
        }
        // Asked again for what is already booked (maybe by that older write): nothing to send.
        if (isLatestBooking(keyHash, awb, date, slot)) {
            saveBooking(conversationId, date, slot);
            return Result.BOOKED;
        }
        UUID id = UUID.randomUUID();
        String body = json.createObjectNode()
                .put("date", date.toString())
                .put("slot", slot)
                .put("note", reference(id))
                .toString();
        try {
            db.sql("INSERT INTO decisions (id, conversation_id, key_hash, awb, body, status) "
                            + "VALUES (?, ?, ?, ?, ?, 'PENDING')")
                    .params(id, conversationId, keyHash, awb, body)
                    .update();
        } catch (DuplicateKeyException e) {
            return Result.UNCONFIRMED; // another request is writing this shipment right now
        }
        retryNeeded.set(true); // stays set if anything fails before the decision is settled
        return send(new Decision(id, conversationId, keyHash, null, awb, body), apiKey, deadline);
    }

    /** Finishes writes that a restart or an outage left open. */
    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        resend(open("d.status IN ('PENDING', 'UNKNOWN')"));
    }

    private List<Decision> open(String condition) {
        return db.sql("SELECT d.id, d.conversation_id, d.key_hash, c.key_enc, d.awb, d.body "
                        + "FROM decisions d JOIN conversations c ON c.id = d.conversation_id "
                        + "WHERE " + condition + " ORDER BY d.created_at")
                .query(Decision.class)
                .list();
    }

    private void resend(List<Decision> open) {
        for (Decision decision : open) {
            try {
                send(decision, vault.decrypt(decision.keyEnc()), Instant.now().plus(Duration.ofSeconds(25)));
            } catch (RuntimeException e) {
                log.warn("Recovery of decision {} failed: {}", decision.id(), e.getClass().getSimpleName());
            }
        }
    }

    /** Every minute, but it returns at once unless a write is waiting: Neon can stay asleep. */
    @Scheduled(fixedDelayString = "${app.tms.retry-every-ms:60000}")
    public void retryUnfinished() {
        if (!retryNeeded.getAndSet(false)) {
            return;
        }
        boolean checked = false;
        try {
            // A young PENDING row is being sent by a request right now, so it is left alone.
            resend(open("(d.status = 'UNKNOWN' OR (d.status = 'PENDING' "
                    + "AND d.updated_at < now() - interval '60 seconds'))"));
            checked = db.sql("SELECT count(*) FROM decisions WHERE status IN ('PENDING', 'UNKNOWN')")
                    .query(Integer.class).single() == 0;
        } finally {
            if (!checked) {
                retryNeeded.set(true);
            }
        }
    }

    private boolean isLatestBooking(String keyHash, String awb, LocalDate date, String slot) {
        return db.sql("SELECT body FROM decisions WHERE key_hash = ? AND awb = ? AND status = 'SUCCEEDED' "
                        + "ORDER BY updated_at DESC LIMIT 1")
                .params(keyHash, awb)
                .query(String.class)
                .optional()
                .map(this::read)
                .filter(body -> body.path("date").asText().equals(date.toString())
                        && body.path("slot").asText().equals(slot))
                .isPresent();
    }

    private List<Decision> unsettled(String keyHash, String awb) {
        return db.sql("SELECT id, conversation_id, key_hash, NULL AS key_enc, awb, body FROM decisions "
                        + "WHERE key_hash = ? AND awb = ? AND status IN ('PENDING', 'UNKNOWN')")
                .params(keyHash, awb)
                .query(Decision.class)
                .list();
    }

    private Result send(Decision decision, String apiKey, Instant deadline) {
        try {
            tms.reattempt(apiKey, decision.awb(), decision.body(), decision.id().toString(), deadline);
            return finish(decision, "SUCCEEDED", Result.BOOKED);
        } catch (TmsException e) {
            if (!e.retryable()) {
                return finish(decision, "FAILED", "OPTED_OUT".equals(e.code()) ? Result.OPTED_OUT : Result.REJECTED);
            }
            // We got no usable answer. The write may still have happened: look before giving up.
            return isOnTimeline(decision, apiKey, deadline)
                    ? finish(decision, "SUCCEEDED", Result.BOOKED)
                    : finish(decision, "UNKNOWN", Result.UNCONFIRMED);
        }
    }

    private boolean isOnTimeline(Decision decision, String apiKey, Instant deadline) {
        try {
            for (JsonNode event : tms.shipment(apiKey, decision.awb(), deadline).path("timeline")) {
                if (event.path("detail").asText().contains(reference(decision.id()))) {
                    return true;
                }
            }
        } catch (TmsException e) {
            log.warn("Could not verify decision {}: {}", decision.id(), e.getMessage());
        }
        return false;
    }

    private Result finish(Decision decision, String status, Result result) {
        // Only an open decision changes: a late answer can never reopen a settled one.
        int changed = db.sql("UPDATE decisions SET status = ?, updated_at = now() "
                        + "WHERE id = ? AND status IN ('PENDING', 'UNKNOWN')")
                .params(status, decision.id())
                .update();
        if (changed == 0) {
            return result;
        }
        db.sql("INSERT INTO events (key_hash, awb, type, detail) VALUES (?, ?, ?, ?)")
                .params(decision.keyHash(), decision.awb(), "WRITE_" + status, decision.body())
                .update();
        if (status.equals("SUCCEEDED")) {
            JsonNode body = read(decision.body());
            saveBooking(decision.conversationId(), LocalDate.parse(body.get("date").asText()),
                    body.get("slot").asText());
        }
        return result;
    }

    private void saveBooking(UUID conversationId, LocalDate date, String slot) {
        db.sql("UPDATE conversations SET booked_date = ?, booked_slot = ? WHERE id = ?")
                .params(date, slot, conversationId)
                .update();
    }

    private JsonNode read(String body) {
        try {
            return json.readTree(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored decision body is not JSON", e);
        }
    }

    /** Goes into the TMS note, so it shows on the timeline and proves our write landed. */
    private static String reference(UUID id) {
        return "ref:" + id.toString().substring(0, 8);
    }
}
