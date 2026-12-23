package com.ndrrescue.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ndrrescue.tms.TmsClient;
import com.ndrrescue.write.DecisionService;
import com.ndrrescue.write.KeyVault;
import com.ndrrescue.write.WriteKind;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Decides what to say and what to write. */
@Service
public class ConversationService {

    /** Longest a customer message may take, TMS write and retries included. */
    private static final Duration BUDGET = Duration.ofSeconds(25);
    private static final int DAYS_AHEAD = 3;
    private static final int MAX_TEXT = 4_000;

    public record Started(UUID conversationId, List<String> messages) {
    }

    record Conversation(UUID id, String keyHash, String keyEnc, String awb, LocalDate draftDate, String draftSlot,
                        LocalDate bookedDate, String bookedSlot, boolean optedOut) {
    }

    private final JdbcClient db;
    private final TmsClient tms;
    private final DecisionService decisions;
    private final KeyVault vault;
    private final Clock clock;
    private final ObjectMapper json;
    /** Messages about one shipment, from any chat, are handled one after the other. */
    private final ReentrantLock[] locks = new ReentrantLock[64];

    ConversationService(JdbcClient db, TmsClient tms, DecisionService decisions, KeyVault vault, Clock clock,
                        ObjectMapper json) {
        this.db = db;
        this.tms = tms;
        this.decisions = decisions;
        this.vault = vault;
        this.clock = clock;
        this.json = json;
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new ReentrantLock();
        }
    }

    public Optional<Started> start(String apiKey, String awb) {
        Instant deadline = Instant.now().plus(BUDGET);
        // Reading from the TMS first also proves the key is valid before anything is stored.
        JsonNode ndr = tms.ndr(apiKey, awb, deadline).path("data").path(0);
        if (ndr.isMissingNode()) {
            return Optional.empty();
        }
        boolean optedOut = tms.shipment(apiKey, awb, deadline).path("opted_out").asBoolean()
                || decisions.stopRequested(apiKey, awb);
        UUID id = UUID.randomUUID();
        String keyHash = vault.hash(apiKey);
        String brand = ndr.path("brand").asText();
        String reason = ndr.path("reason_code").asText();
        db.sql("INSERT INTO conversations (id, key_hash, key_enc, awb, brand, reason_code) VALUES (?, ?, ?, ?, ?, ?)")
                .params(id, keyHash, vault.encrypt(apiKey), awb, brand, reason)
                .update();
        db.sql("INSERT INTO events (key_hash, awb, type, detail) VALUES (?, ?, 'CONVERSATION_STARTED', ?)")
                .params(keyHash, awb, reason)
                .update();
        if (optedOut) {
            markOptedOut(id);
            return Optional.of(new Started(id, List.of()));
        }
        String opening = Templates.opening(brand, reason);
        save(id, "OUT", opening);
        return Optional.of(new Started(id, List.of(opening)));
    }

    /** Returns the replies, or empty if there is no such conversation. */
    public Optional<List<String>> handle(UUID id, String text) {
        Optional<Conversation> found = find(id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        boolean stop = Rules.stop(text);
        if (stop && !found.get().optedOut()) {
            // Recorded before we queue for the shipment, so a message still being handled stays silent.
            markShipmentOptedOut(found.get());
        }
        String shipment = found.get().keyHash() + "|" + found.get().awb();
        ReentrantLock lock = locks[Math.floorMod(shipment.hashCode(), locks.length)];
        lock.lock();
        try {
            Conversation chat = find(id).orElseThrow(); // read again: it may have changed while we waited
            save(id, "IN", stored(text));
            String reply;
            if (stop && !found.get().optedOut()) {
                reply = optOut(chat);
            } else if (chat.optedOut()) {
                return Optional.of(List.of());
            } else {
                reply = reply(chat, stored(text));
                if (find(id).orElseThrow().optedOut() && !reply.equals(Templates.OPTED_OUT)) {
                    return Optional.of(List.of()); // STOP arrived while we were working
                }
            }
            save(id, "OUT", reply);
            return Optional.of(List.of(reply));
        } finally {
            lock.unlock();
        }
    }

    private void markShipmentOptedOut(Conversation chat) {
        db.sql("UPDATE conversations SET opted_out = true WHERE key_hash = ? AND awb = ?")
                .params(chat.keyHash(), chat.awb())
                .update();
    }

    /** One short confirmation, then silence. The TMS call is retried until it gets through. */
    private String optOut(Conversation chat) {
        decisions.write(chat.id(), vault.decrypt(chat.keyEnc()), chat.awb(), WriteKind.OPT_OUT,
                json.createObjectNode(), Instant.now().plus(BUDGET));
        return Templates.OPTED_OUT;
    }

    /** Postgres cannot hold a zero byte, and nothing sensible needs more than this. */
    private static String stored(String text) {
        String clean = text.replace("\u0000", "");
        return clean.length() <= MAX_TEXT ? clean : clean.substring(0, MAX_TEXT);
    }

    private String reply(Conversation chat, String text) {
        LocalDate today = LocalDate.now(clock);
        RescheduleParser.Parsed said = RescheduleParser.parse(text, today);
        // Keep what was said earlier (after a booking, "no, evening" keeps the booked day),
        // but never a day or slot the customer has just refused.
        LocalDate earlierDate = chat.draftDate() != null ? chat.draftDate() : chat.bookedDate();
        String earlierSlot = chat.draftSlot() != null ? chat.draftSlot() : chat.bookedSlot();
        boolean dateRefused = earlierDate != null && said.refusedDates().contains(earlierDate);
        boolean slotRefused = earlierSlot != null && said.refusedSlots().contains(earlierSlot);
        LocalDate date = said.date() != null ? said.date() : dateRefused ? null : earlierDate;
        String slot = said.slot() != null ? said.slot() : slotRefused ? null : earlierSlot;

        boolean nothingNew = said.date() == null && said.slot() == null && !dateRefused && !slotRefused
                && chat.draftDate() == null; // a draft date means a change still waiting to be confirmed
        // A bare "yes" after a booking writes nothing. A restated day goes on to the write service,
        // which asks the TMS whether the earlier booking still stands.
        if (chat.bookedDate() != null && nothingNew) {
            return said.ambiguous() ? Templates.askDay(openDays(today)) : confirmBooking(chat, today);
        }
        if (said.ambiguous()) {
            return Templates.askDay(openDays(today));
        }
        if (date != null && !openDays(today).contains(date)) {
            saveDraft(chat.id(), null, slot);
            return Templates.notAvailable(date, openDays(today));
        }
        saveDraft(chat.id(), date, slot);
        if (date == null) {
            return Templates.askDay(openDays(today));
        }
        if (slot == null) {
            return Templates.ASK_SLOT;
        }
        if (date.equals(today) && slotOver(slot)) {
            saveDraft(chat.id(), date, null);
            return Templates.slotPassed(slot);
        }
        ObjectNode request = json.createObjectNode().put("date", date.toString()).put("slot", slot);
        DecisionService.Result result = decisions.write(chat.id(), vault.decrypt(chat.keyEnc()), chat.awb(),
                WriteKind.REATTEMPT, request, Instant.now().plus(BUDGET));
        if (result != DecisionService.Result.UNCONFIRMED) {
            saveDraft(chat.id(), null, null);
        }
        if (result == DecisionService.Result.OPTED_OUT) {
            markOptedOut(chat.id());
        }
        return switch (result) {
            case DONE -> Templates.booked(date, slot);
            case UNCONFIRMED -> Templates.NOT_CONFIRMED;
            case REJECTED -> Templates.REJECTED;
            case OPTED_OUT -> Templates.OPTED_OUT;
        };
    }

    /** "Yes, correct" after a booking: say it is booked only if the TMS still says so. */
    private String confirmBooking(Conversation chat, LocalDate today) {
        ObjectNode request = json.createObjectNode()
                .put("date", chat.bookedDate().toString())
                .put("slot", chat.bookedSlot());
        return switch (decisions.check(vault.decrypt(chat.keyEnc()), chat.awb(), WriteKind.REATTEMPT, request,
                Instant.now().plus(BUDGET))) {
            case YES -> Templates.alreadyBooked(chat.bookedDate(), chat.bookedSlot());
            case NO -> Templates.changedSince(openDays(today));
            case UNKNOWN -> Templates.CANNOT_CHECK;
        };
    }

    /** Today to three days ahead, never a Sunday. */
    private List<LocalDate> openDays(LocalDate today) {
        return today.datesUntil(today.plusDays(DAYS_AHEAD + 1))
                .filter(day -> day.getDayOfWeek() != DayOfWeek.SUNDAY)
                .filter(day -> !day.equals(today) || !slotOver("evening"))
                .toList();
    }

    private boolean slotOver(String slot) {
        int endHour = switch (slot) {
            case "morning" -> 12;
            case "afternoon" -> 16;
            default -> 20;
        };
        return LocalTime.now(clock).getHour() >= endHour;
    }

    private Optional<Conversation> find(UUID id) {
        return db.sql("SELECT id, key_hash, key_enc, awb, draft_date, draft_slot, booked_date, booked_slot, "
                        + "opted_out FROM conversations WHERE id = ?")
                .param(id)
                .query(Conversation.class)
                .optional();
    }

    private void markOptedOut(UUID id) {
        db.sql("UPDATE conversations SET opted_out = true WHERE id = ?").param(id).update();
    }

    private void saveDraft(UUID id, LocalDate date, String slot) {
        db.sql("UPDATE conversations SET draft_date = ?, draft_slot = ? WHERE id = ?")
                .params(date, slot, id)
                .update();
    }

    private void save(UUID id, String direction, String body) {
        db.sql("INSERT INTO messages (conversation_id, direction, body) VALUES (?, ?, ?)")
                .params(id, direction, body)
                .update();
    }
}
