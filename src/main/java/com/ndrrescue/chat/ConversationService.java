package com.ndrrescue.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.ndrrescue.tms.TmsClient;
import com.ndrrescue.write.DecisionService;
import com.ndrrescue.write.KeyVault;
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
    /** Two messages for one chat are handled one after the other. */
    private final ReentrantLock[] locks = new ReentrantLock[64];

    ConversationService(JdbcClient db, TmsClient tms, DecisionService decisions, KeyVault vault, Clock clock) {
        this.db = db;
        this.tms = tms;
        this.decisions = decisions;
        this.vault = vault;
        this.clock = clock;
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
        boolean optedOut = tms.shipment(apiKey, awb, deadline).path("opted_out").asBoolean();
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
        ReentrantLock lock = locks[Math.floorMod(id.hashCode(), locks.length)];
        lock.lock();
        try {
            return find(id).map(conversation -> {
                save(id, "IN", text);
                if (conversation.optedOut()) {
                    return List.<String>of();
                }
                String reply = reply(conversation, text);
                save(id, "OUT", reply);
                return List.of(reply);
            });
        } finally {
            lock.unlock();
        }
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
        if (chat.bookedDate() != null && (nothingNew
                || (chat.bookedDate().equals(date) && chat.bookedSlot().equals(slot) && chat.draftDate() == null))) {
            return said.ambiguous()
                    ? Templates.askDay(openDays(today))
                    : Templates.alreadyBooked(chat.bookedDate(), chat.bookedSlot());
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
        DecisionService.Result result = decisions.reattempt(chat.id(), vault.decrypt(chat.keyEnc()), chat.awb(),
                date, slot, Instant.now().plus(BUDGET));
        if (result != DecisionService.Result.UNCONFIRMED) {
            saveDraft(chat.id(), null, null);
        }
        if (result == DecisionService.Result.OPTED_OUT) {
            markOptedOut(chat.id());
        }
        return switch (result) {
            case BOOKED -> Templates.booked(date, slot);
            case UNCONFIRMED -> Templates.NOT_CONFIRMED;
            case REJECTED -> Templates.REJECTED;
            case OPTED_OUT -> Templates.OPTED_OUT;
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
