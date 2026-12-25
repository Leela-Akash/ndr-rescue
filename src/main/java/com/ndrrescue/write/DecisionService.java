package com.ndrrescue.write;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ndrrescue.tms.TmsClient;
import com.ndrrescue.tms.TmsException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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

    /** DONE means the TMS shows it. */
    public enum Result { DONE, UNCONFIRMED, REJECTED, OPTED_OUT, TAKEN_OVER }

    private static final Logger log = LoggerFactory.getLogger(DecisionService.class);
    private static final String OPEN = "status IN ('PENDING', 'UNKNOWN')";

    private record Decision(UUID id, UUID conversationId, String keyHash, String keyEnc, String awb,
                            WriteKind kind, String body) {
    }

    private final JdbcClient db;
    private final TmsClient tms;
    private final KeyVault vault;
    private final ObjectMapper json;
    /** Set when a write is left open, so the retry job touches the database only then. */
    private final AtomicBoolean retryNeeded = new AtomicBoolean(true); // unknown after a restart

    DecisionService(JdbcClient db, TmsClient tms, KeyVault vault, ObjectMapper json) {
        this.db = db;
        this.tms = tms;
        this.vault = vault;
        this.json = json;
    }

    public Result write(UUID conversationId, String apiKey, String awb, WriteKind kind, ObjectNode request,
                        Instant deadline) {
        return write(conversationId, apiKey, awb, kind, request, deadline, false);
    }

    /**
     * The one request that came in the same message as the customer's STOP. The opt-out is already on
     * record and is sent after this: the TMS refuses every write once it has it.
     */
    public Result writeBeforeStop(UUID conversationId, String apiKey, String awb, WriteKind kind,
                                  ObjectNode request, Instant deadline) {
        return write(conversationId, apiKey, awb, kind, request, deadline, true);
    }

    /**
     * Saves a STOP, in one statement: from now on nothing else is written for this shipment, and the
     * opt-out is sent even after a restart. True if no chat of the shipment had opted out before.
     */
    public boolean recordStop(UUID conversationId, String apiKey, String awb) {
        String keyHash = vault.hash(apiKey);
        int marked = db.sql("""
                        WITH dropped AS (
                            UPDATE decisions SET status = 'SUPERSEDED', updated_at = now()
                             WHERE key_hash = :key AND awb = :awb AND status IN ('PENDING', 'UNKNOWN')
                               AND kind <> 'OPT_OUT'),
                        saved AS (
                            INSERT INTO decisions (id, conversation_id, key_hash, awb, kind, body, status)
                            SELECT :id, :conversation, :key, :awb, 'OPT_OUT', '{}', 'PENDING'
                             WHERE NOT EXISTS (SELECT 1 FROM decisions
                                                WHERE key_hash = :key AND awb = :awb AND kind = 'OPT_OUT')),
                        marked AS (
                            UPDATE conversations SET opted_out = true
                             WHERE key_hash = :key AND awb = :awb AND NOT opted_out
                            RETURNING 1)
                        SELECT count(*) FROM marked""")
                .param("key", keyHash)
                .param("awb", awb)
                .param("id", UUID.randomUUID())
                .param("conversation", conversationId)
                .query(Integer.class)
                .single();
        retryNeeded.set(true);
        return marked > 0;
    }

    /** Sends a saved opt-out that the TMS has not taken yet. The retry job does the same if this fails. */
    public void sendStop(String apiKey, String awb, Instant deadline) {
        for (Decision decision : unsettled(vault.hash(apiKey), awb)) {
            if (decision.kind() == WriteKind.OPT_OUT) {
                send(decision, apiKey, deadline, false);
            }
        }
    }

    private Result write(UUID conversationId, String apiKey, String awb, WriteKind kind, ObjectNode request,
                         Instant deadline, boolean beforeStop) {
        String keyHash = vault.hash(apiKey);
        // A parcel on its way back is finished: only STOP may still be written for it.
        if (kind != WriteKind.OPT_OUT && closed(keyHash, awb)) {
            return Result.REJECTED;
        }
        if (kind == WriteKind.OPT_OUT) {
            // STOP never waits behind an older write: those are dropped, not retried.
            db.sql("UPDATE decisions SET status = 'SUPERSEDED', updated_at = now() "
                            + "WHERE key_hash = ? AND awb = ? AND " + OPEN)
                    .params(keyHash, awb)
                    .update();
        } else {
            // An older unfinished write must be settled first, or its retry could undo this one.
            for (Decision older : unsettled(keyHash, awb)) {
                if (beforeStop && older.kind() == WriteKind.OPT_OUT) {
                    continue; // it goes after this request
                }
                if (send(older, apiKey, deadline, false) == Result.UNCONFIRMED) {
                    return Result.UNCONFIRMED;
                }
            }
            if (closed(keyHash, awb)) {
                return Result.REJECTED; // the older write was the return
            }
            // We did exactly this before. Send nothing only if the TMS still shows it: the desk, a
            // return or a later change may have undone it since.
            if (wroteBefore(keyHash, awb, kind, request)) {
                switch (check(apiKey, awb, kind, request, deadline)) {
                    case YES -> {
                        note(keyHash, awb, "WRITE_ALREADY_THERE", kind.name());
                        saveDone(conversationId, kind, request.toString());
                        return Result.DONE;
                    }
                    case UNKNOWN -> {
                        return Result.UNCONFIRMED;
                    }
                    case NO -> {
                        if (closed(keyHash, awb)) {
                            return Result.REJECTED; // the look we just took showed it has been returned
                        }
                        log.info("An earlier {} no longer holds, writing again", kind);
                    }
                }
            }
        }
        UUID id = UUID.randomUUID();
        ObjectNode withReference = request.deepCopy();
        if (kind == WriteKind.REATTEMPT) {
            withReference.put("note", reference(id));
        } else if (kind == WriteKind.RTO) {
            withReference.put("reason", request.path("reason").asText() + " " + reference(id));
        }
        String body = withReference.toString();
        try {
            db.sql("INSERT INTO decisions (id, conversation_id, key_hash, awb, kind, body, status) "
                            + "VALUES (?, ?, ?, ?, ?, ?, 'PENDING')")
                    .params(id, conversationId, keyHash, awb, kind.name(), body)
                    .update();
        } catch (DuplicateKeyException e) {
            return Result.UNCONFIRMED; // another request is writing this shipment right now
        }
        retryNeeded.set(true); // stays set if anything fails before the decision is settled
        Decision decision = new Decision(id, conversationId, keyHash, null, awb, kind, body);
        // Looked at last, just before the call: a person may have stepped in while we were working.
        if (kind != WriteKind.OPT_OUT && takenOver(conversationId)) {
            return finish(decision, "SUPERSEDED", Result.TAKEN_OVER);
        }
        return send(decision, apiKey, deadline, beforeStop);
    }

    public enum Check { YES, NO, UNKNOWN }

    /** Asks the TMS whether the shipment is still in the state a write asked for. */
    public Check check(String apiKey, String awb, WriteKind kind, JsonNode request, Instant deadline) {
        try {
            JsonNode shipment = tms.shipment(apiKey, awb, deadline);
            if (closedStatus(shipment.path("status").asText())) {
                recordClosed(vault.hash(apiKey), awb);
                return kind == WriteKind.RTO ? Check.YES : Check.NO;
            }
            return kind.holds(shipment, request) ? Check.YES : Check.NO;
        } catch (TmsException e) {
            log.warn("Could not check a {} with the TMS: {}", kind, e.getMessage());
            return Check.UNKNOWN;
        }
    }

    /** Returned, delivered or cancelled: nothing about its delivery can change any more. */
    public static boolean closedStatus(String status) {
        return status.startsWith("RTO") || status.equals("DELIVERED") || status.equals("CANCELLED");
    }

    public void recordClosed(String keyHash, String awb) {
        db.sql("INSERT INTO events (key_hash, awb, type, detail) VALUES (?, ?, 'SHIPMENT_CLOSED', 'no more changes')")
                .params(keyHash, awb)
                .update();
    }

    /** As far as we know: what the TMS showed us, or a return we made ourselves. No TMS call. */
    public boolean closed(String keyHash, String awb) {
        return db.sql("SELECT EXISTS (SELECT 1 FROM events WHERE key_hash = ? AND awb = ? AND type = 'SHIPMENT_CLOSED') "
                        + "OR EXISTS (SELECT 1 FROM decisions WHERE key_hash = ? AND awb = ? AND kind = 'RTO' "
                        + "AND status = 'SUCCEEDED')")
                .params(keyHash, awb, keyHash, awb)
                .query(Boolean.class)
                .single();
    }

    /** True if the TMS has confirmed a write of this kind for the shipment. */
    public boolean saved(String keyHash, String awb, WriteKind kind) {
        return db.sql("SELECT EXISTS (SELECT 1 FROM decisions WHERE key_hash = ? AND awb = ? AND kind = ? "
                        + "AND status = 'SUCCEEDED')")
                .params(keyHash, awb, kind.name())
                .query(Boolean.class)
                .single();
    }

    /** True once the customer's STOP is on record here, even if the TMS has not taken it yet. */
    public boolean stopRequested(String apiKey, String awb) {
        return stopRecorded(vault.hash(apiKey), awb);
    }

    private boolean stopRecorded(String keyHash, String awb) {
        return db.sql("SELECT count(*) FROM decisions WHERE key_hash = ? AND awb = ? AND kind = 'OPT_OUT'")
                .params(keyHash, awb)
                .query(Integer.class)
                .single() > 0;
    }

    /** Finishes writes that a restart or an outage left open. */
    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        resend(open("d." + OPEN));
    }

    private List<Decision> open(String condition) {
        return db.sql("SELECT d.id, d.conversation_id, d.key_hash, c.key_enc, d.awb, d.kind, d.body "
                        + "FROM decisions d JOIN conversations c ON c.id = d.conversation_id "
                        + "WHERE " + condition + " ORDER BY d.created_at")
                .query(Decision.class)
                .list();
    }

    private void resend(List<Decision> open) {
        for (Decision decision : open) {
            if (decision.kind() != WriteKind.OPT_OUT && takenOver(decision.conversationId())) {
                continue; // waits until the chat is handed back
            }
            try {
                send(decision, vault.decrypt(decision.keyEnc()), Instant.now().plus(Duration.ofSeconds(25)), false);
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
            // Writes of a chat a person holds wait for the hand-back; they must not keep the database awake.
            checked = db.sql("SELECT count(*) FROM decisions d WHERE " + OPEN + " AND (kind = 'OPT_OUT' OR NOT EXISTS "
                            + "(SELECT 1 FROM conversations c WHERE c.id = d.conversation_id AND c.taken_over))")
                    .query(Integer.class).single() == 0;
        } finally {
            if (!checked) {
                retryNeeded.set(true);
            }
        }
    }

    /** A chat was handed back: its unfinished writes are looked at again. */
    public void wake() {
        retryNeeded.set(true);
    }

    private boolean takenOver(UUID conversationId) {
        return db.sql("SELECT taken_over FROM conversations WHERE id = ?").param(conversationId)
                .query(Boolean.class).optional().orElse(false);
    }

    private boolean wroteBefore(String keyHash, String awb, WriteKind kind, ObjectNode request) {
        return db.sql("SELECT body FROM decisions WHERE key_hash = ? AND awb = ? AND kind = ? "
                        + "AND status = 'SUCCEEDED' ORDER BY updated_at DESC LIMIT 1")
                .params(keyHash, awb, kind.name())
                .query(String.class)
                .optional()
                .map(this::read)
                .filter(earlier -> sameRequest(kind, earlier, request))
                .isPresent();
    }

    private static boolean sameRequest(WriteKind kind, JsonNode earlier, JsonNode request) {
        return switch (kind) {
            case REATTEMPT -> earlier.path("date").equals(request.path("date"))
                    && earlier.path("slot").equals(request.path("slot"));
            case ADDRESS -> earlier.path("line1").equals(request.path("line1"))
                    && earlier.path("landmark").equals(request.path("landmark"))
                    && earlier.path("pincode").equals(request.path("pincode"));
            case PAYMENT, RTO, OPT_OUT -> true;
        };
    }

    private List<Decision> unsettled(String keyHash, String awb) {
        return db.sql("SELECT id, conversation_id, key_hash, NULL AS key_enc, awb, kind, body FROM decisions "
                        + "WHERE key_hash = ? AND awb = ? AND " + OPEN)
                .params(keyHash, awb)
                .query(Decision.class)
                .list();
    }

    private Result send(Decision decision, String apiKey, Instant deadline, boolean beforeStop) {
        // STOP beats everything, also a write that was already queued or waiting for a retry. The one
        // exception is the request made in the STOP message itself, and only while that message is handled.
        if (decision.kind() != WriteKind.OPT_OUT && !beforeStop
                && stopRecorded(decision.keyHash(), decision.awb())) {
            return finish(decision, "SUPERSEDED", Result.OPTED_OUT);
        }
        if (decision.kind() != WriteKind.OPT_OUT && decision.kind() != WriteKind.RTO
                && closed(decision.keyHash(), decision.awb())) {
            return finish(decision, "SUPERSEDED", Result.REJECTED); // returned while this one was waiting
        }
        // Counted only for the timeline: how often this request really went out.
        AtomicInteger sends = new AtomicInteger();
        try {
            tms.write(apiKey, decision.awb(), decision.kind().path(), decision.body(), decision.id().toString(),
                    deadline, () -> {
                        boolean wanted = decision.kind() == WriteKind.OPT_OUT
                                || ((beforeStop || !stopRecorded(decision.keyHash(), decision.awb()))
                                        && !takenOver(decision.conversationId()));
                        if (wanted) {
                            sends.incrementAndGet();
                        }
                        return wanted;
                    });
            noteRetries(decision, sends.get());
            return finish(decision, "SUCCEEDED", Result.DONE);
        } catch (TmsException e) {
            noteRetries(decision, sends.get());
            if (TmsClient.WITHDRAWN.equals(e.code())) {
                return finish(decision, "SUPERSEDED",
                        !beforeStop && stopRecorded(decision.keyHash(), decision.awb())
                                ? Result.OPTED_OUT : Result.TAKEN_OVER);
            }
            if (!e.retryable()) {
                return finish(decision, "FAILED", "OPTED_OUT".equals(e.code()) ? Result.OPTED_OUT : Result.REJECTED);
            }
            // We got no usable answer. The write may still have happened: look before giving up.
            if (!isOnShipment(decision, apiKey, deadline)) {
                return finish(decision, "UNKNOWN", Result.UNCONFIRMED);
            }
            note(decision.keyHash(), decision.awb(), "WRITE_VERIFIED", decision.kind().name());
            return finish(decision, "SUCCEEDED", Result.DONE);
        }
    }

    private void noteRetries(Decision decision, int sends) {
        if (sends > 1) {
            note(decision.keyHash(), decision.awb(), "WRITE_RETRIED", decision.kind().name() + " " + sends);
        }
    }

    /** A line for the timeline. It must never change what happens to the write, so a failure is only logged. */
    private void note(String keyHash, String awb, String type, String detail) {
        try {
            db.sql("INSERT INTO events (key_hash, awb, type, detail) VALUES (?, ?, ?, ?)")
                    .params(keyHash, awb, type, detail)
                    .update();
        } catch (RuntimeException e) {
            log.warn("Timeline line {} not recorded: {}", type, e.getClass().getSimpleName());
        }
    }

    /** Our reference on the timeline proves it; writes without a note are proved by the new state. */
    private boolean isOnShipment(Decision decision, String apiKey, Instant deadline) {
        try {
            JsonNode shipment = tms.shipment(apiKey, decision.awb(), deadline);
            if (decision.kind() != WriteKind.REATTEMPT && decision.kind() != WriteKind.RTO) {
                return decision.kind().holds(shipment, read(decision.body()));
            }
            for (JsonNode event : shipment.path("timeline")) {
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
        int changed = db.sql("UPDATE decisions SET status = ?, updated_at = now() WHERE id = ? AND " + OPEN)
                .params(status, decision.id())
                .update();
        if (changed == 0) {
            return result;
        }
        // The event names the write only: addresses do not belong in the timeline or the logs.
        db.sql("INSERT INTO events (key_hash, awb, type, detail) VALUES (?, ?, ?, ?)")
                .params(decision.keyHash(), decision.awb(), "WRITE_" + status, decision.kind().name())
                .update();
        if (status.equals("SUCCEEDED")) {
            saveDone(decision.conversationId(), decision.kind(), decision.body());
        }
        return result;
    }

    private void saveDone(UUID conversationId, WriteKind kind, String body) {
        db.sql("UPDATE conversations SET done_kind = ?, done_body = ? WHERE id = ?")
                .params(kind.name(), body, conversationId)
                .update();
        if (kind == WriteKind.REATTEMPT) {
            JsonNode request = read(body);
            db.sql("UPDATE conversations SET booked_date = ?::date, booked_slot = ? WHERE id = ?")
                    .params(request.path("date").asText(), request.path("slot").asText(), conversationId)
                    .update();
        }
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
