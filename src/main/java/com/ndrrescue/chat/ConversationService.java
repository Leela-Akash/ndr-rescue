package com.ndrrescue.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ndrrescue.brand.Brands;
import com.ndrrescue.llm.Classifier;
import com.ndrrescue.llm.Label;
import com.ndrrescue.llm.Masker;
import com.ndrrescue.llm.ModelBudget;
import com.ndrrescue.tms.TmsClient;
import com.ndrrescue.tms.TmsException;
import com.ndrrescue.write.DecisionService;
import com.ndrrescue.write.KeyVault;
import com.ndrrescue.write.WriteKind;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Decides what to say and what to write. */
@Service
public class ConversationService {

    private static final Logger log = LoggerFactory.getLogger(ConversationService.class);

    /**
     * Longest one request may take, mostly spent queueing for the TMS's 30 calls a minute. Just under one
     * window, so a burst is served rather than refused. A write that still does not get through is
     * retried in the background and the customer is told it is not confirmed yet.
     */
    private static final Duration MAX_WAIT = Duration.ofSeconds(55);
    /** A booking this new is taken as standing when the TMS has no calls to spare. */
    private static final Duration FRESH = Duration.ofMinutes(2);
    /** When the request being served on this thread has to be answered. */
    private static final ThreadLocal<Instant> DEADLINE = new ThreadLocal<>();

    /** Set while the request made in a STOP message is carried out, before the opt-out is sent. */
    private static final ThreadLocal<Boolean> BEFORE_STOP = new ThreadLocal<>();

    private static boolean beforeStop() {
        return BEFORE_STOP.get() != null;
    }

    private static Instant deadline() {
        Instant set = DEADLINE.get();
        return set != null ? set : Instant.now().plus(MAX_WAIT);
    }

    private static final int DAYS_AHEAD = 3;
    private static final int MAX_TEXT = 4_000;
    private static final Pattern SPACES = Pattern.compile("\\s++");

    public record Started(UUID conversationId, List<String> messages) {
    }

    record Conversation(UUID id, String keyHash, String keyEnc, String awb, String reasonCode, LocalDate draftDate, String draftSlot,
                        LocalDate bookedDate, String bookedSlot, boolean optedOut,
                        String askKind, String askBody, String doneKind, String doneBody, String lang) {

        Templates say() {
            return new Templates(Lang.valueOf(lang));
        }
    }

    /** Requests from the public pages that may be in progress at once: the grader's endpoints have their own. */
    public final Semaphore pageRequests = new Semaphore(3);

    private final JdbcClient db;
    private final TmsClient tms;
    private final DecisionService decisions;
    private final KeyVault vault;
    private final Clock clock;
    private final ObjectMapper json;
    private final Classifier classifier;
    private final ModelBudget budget;
    private final Reminders reminders;
    private final Brands brands;
    /** Messages about one shipment, from any chat, are handled one after the other. */
    private final ReentrantLock[] locks = new ReentrantLock[64];

    ConversationService(JdbcClient db, TmsClient tms, DecisionService decisions, KeyVault vault, Clock clock,
                        ObjectMapper json, Classifier classifier,
                        ModelBudget budget, Reminders reminders, Brands brands) {
        this.reminders = reminders;
        this.brands = brands;
        this.db = db;
        this.tms = tms;
        this.decisions = decisions;
        this.vault = vault;
        this.clock = clock;
        this.json = json;
        this.classifier = classifier;
        this.budget = budget;
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new ReentrantLock();
        }
    }

    public Optional<Started> start(String apiKey, String awb) {
        return start(apiKey, awb, "EVAL");
    }

    /** source is EVAL (grader hook), WEB (demo chat page) or FEED (NDR feed). */
    public Optional<Started> start(String apiKey, String awb, String source) {
        Instant deadline = Instant.now().plus(MAX_WAIT);
        // Reading from the TMS first also proves the key is valid before anything is stored.
        JsonNode ndr = tms.ndr(apiKey, awb, deadline).path("data").path(0);
        if (ndr.isMissingNode()) {
            return Optional.empty();
        }
        JsonNode shipment = tms.shipment(apiKey, awb, deadline);
        boolean optedOut = shipment.path("opted_out").asBoolean() || decisions.stopRequested(apiKey, awb);
        UUID id = UUID.randomUUID();
        String keyHash = vault.hash(apiKey);
        String brand = ndr.path("brand").asText();
        String reason = ndr.path("reason_code").asText();
        db.sql("INSERT INTO conversations (id, key_hash, key_enc, awb, brand, reason_code, source, city) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
                .params(id, keyHash, vault.encrypt(apiKey), awb, brand, reason, source,
                        shipment.path("address").path("city").textValue())
                .update();
        saveAttemptTime(id, ndr.path("attempted_at").asText());
        db.sql("INSERT INTO events (key_hash, awb, type, detail) VALUES (?, ?, 'CONVERSATION_STARTED', ?)")
                .params(keyHash, awb, reason)
                .update();
        if (optedOut) {
            markOptedOut(id);
            return Optional.of(new Started(id, List.of()));
        }
        String preferred = ndr.path("customer").path("preferred_language").asText();
        Brands.Brand rules = brands.of(brand);
        Lang lang = allowed(rules, preferred.equals("hi") ? Lang.HI : preferred.equals("ta") ? Lang.TA : Lang.EN);
        setLanguage(id, lang);
        boolean closed = DecisionService.closedStatus(shipment.path("status").asText());
        if (closed) {
            decisions.recordClosed(keyHash, awb);
            // Nothing to chase with the customer; the desk should look.
            db.sql("UPDATE conversations SET reminded_at = now(), needs_human = true WHERE id = ?").param(id).update();
        }
        String opening = closed ? new Templates(lang).parcelClosed()
                : new Templates(lang).opening(brand, reason, rules.formal());
        save(id, "OUT", opening);
        reminders.opened(source);
        return Optional.of(new Started(id, List.of(opening)));
    }

    /** Only for the console's "reached within 30 minutes"; a time the TMS does not give is simply left out. */
    private void saveAttemptTime(UUID id, String attemptedAt) {
        try {
            db.sql("UPDATE conversations SET attempted_at = ?::timestamptz WHERE id = ?")
                    .params(Instant.parse(attemptedAt).toString(), id)
                    .update();
        } catch (DateTimeParseException e) {
            log.debug("No attempt time for conversation {}", id);
        }
    }

    /** Returns the replies, or empty if there is no such conversation. */
    public Optional<List<String>> handle(UUID id, String text) {
        Optional<Conversation> found = find(id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        DEADLINE.set(Instant.now().plus(MAX_WAIT));
        try {
            return answer(id, text, found.get());
        } finally {
            DEADLINE.remove();
        }
    }

    private Optional<List<String>> answer(UUID id, String text, Conversation before) {
        boolean stop = Rules.stop(stored(text));
        String apiKey = vault.decrypt(before.keyEnc());
        // Saved before we queue for the shipment, so no other message can write or reply after it.
        boolean firstStop = stop && decisions.recordStop(id, apiKey, before.awb()) && !before.optedOut();
        if (stop && !firstStop) {
            decisions.sendStop(apiKey, before.awb(), deadline());
        }
        String shipment = before.keyHash() + "|" + before.awb();
        ReentrantLock lock = locks[Math.floorMod(shipment.hashCode(), locks.length)];
        if (!acquire(lock)) {
            // Far too many messages at once for one parcel: answer, do not hold a thread for ever.
            if (firstStop) {
                decisions.sendStop(apiKey, before.awb(), deadline());
                return Optional.of(List.of(before.say().optedOut()));
            }
            boolean silent = stop || before.optedOut() || takenOver(id);
            return Optional.of(silent ? List.of() : List.of(before.say().clarify()));
        }
        try {
            Brands.Brand rules = brands.of(brandOf(id));
            Lang.of(Words.normalise(stored(text)).text()).ifPresent(lang -> setLanguage(id, allowed(rules, lang)));
            Conversation chat = find(id).orElseThrow(); // read again: it may have changed while we waited
            save(id, "IN", stored(text));
            db.sql("UPDATE conversations SET last_in_at = now() WHERE id = ?").param(id).update();
            String reply;
            if (firstStop) {
                String done = "";
                try {
                    done = takenOver(id) || decisions.closed(chat.keyHash(), chat.awb()) ? ""
                            : requestBeforeStop(chat, stored(text));
                } finally {
                    decisions.sendStop(apiKey, chat.awb(), deadline());
                }
                // one final message, then silence
                done = done.replace(chat.say().optedOut(), "").strip();
                reply = done.isEmpty() ? chat.say().optedOut() : done + " " + chat.say().optedOut();
            } else if (chat.optedOut() || takenOver(id)) {
                return Optional.of(List.of()); // silent: opted out, or a person is handling this chat
            } else {
                if (Rules.wantsPerson(stored(text))) {
                    reply = forAPerson(chat, stored(text));
                } else if (Rules.writesInstead(stored(text))) {
                    reply = continueHere(chat, stored(text));
                } else {
                    reply = decisions.closed(chat.keyHash(), chat.awb()) ? closed(chat, stored(text))
                            : reply(chat, stored(text));
                }
                if (find(id).orElseThrow().optedOut() && !reply.equals(chat.say().optedOut())) {
                    return Optional.of(List.of()); // STOP arrived while we were working
                }
                if (takenOver(id)) {
                    ask(id, null, null); // whatever we were about to ask is not asked
                    saveDraft(id, null, null);
                    return Optional.of(List.of()); // a person took the chat while we were working
                }
            }
            save(id, "OUT", reply);
            return Optional.of(List.of(reply));
        } finally {
            lock.unlock();
        }
    }

    /**
     * What else a STOP message clearly and completely asked for, done now, because nothing can be asked
     * afterwards. Anything doubtful or half-said is left alone. Returns what to tell the customer.
     */
    private String requestBeforeStop(Conversation chat, String text) {
        String rest = Rules.withoutStop(text);
        if (rest == null) {
            return "";
        }
        LocalDate today = LocalDate.now(clock);
        Words.Normalised words = Words.normalise(rest);
        String said = words.text();
        if (Rules.empty(said) || Rules.promise(said) || Rules.question(said) || Rules.hedged(said)
                || Rules.conditional(said) || Rules.keeps(said)) {
            return "";
        }
        // "ok tomorrow evening" after "return it?" asks for a delivery: it is not a yes to the return.
        RescheduleParser.Parsed named = RescheduleParser.parse(said, today);
        boolean noDayOrTime = named.date() == null && named.slot() == null && !named.ambiguous();
        boolean sameAsGuess = !named.ambiguous()
                && (named.date() == null || named.date().equals(chat.draftDate()))
                && (named.slot() == null || named.slot().equals(chat.draftSlot()));
        BEFORE_STOP.set(true);
        try {
            if ("RETURN".equals(chat.askKind()) && noDayOrTime
                    && (Rules.clearYes(said) || Rules.confirmsReturn(said))) {
                return returnParcel(chat);
            }
            if ("PAY".equals(chat.askKind()) && noDayOrTime && Rules.clearYes(said)) {
                return payOnline(chat);
            }
            if ("GUESS".equals(chat.askKind()) && sameAsGuess && Rules.clearYes(said)) {
                return reschedule(chat, RescheduleParser.parse("", today), today);
            }
            return requests(chat, rest, words.guessed(), today);
        } finally {
            BEFORE_STOP.remove();
        }
    }

    /** A complete address, a payment switch, and a day with its time: each only if wholly in this message. */
    private String requests(Conversation chat, String raw, boolean guessed, LocalDate today) {
        AddressReader.Address address = AddressReader.read(raw);
        String spoken = Words.normalise(address.present() ? address.rest() : raw).text();
        RescheduleParser.Parsed when = RescheduleParser.parse(spoken, today);
        boolean namesDay = when.date() != null || when.slot() != null;
        boolean completeAddress = address.present() && !address.badPincode() && address.line1() != null
                && address.landmark() != null && address.pincode() != null;
        if (!completeAddress && (Rules.returnIt(Words.normalise(raw).text()) || (!namesDay && Rules.unwanted(spoken)))) {
            return chat.say().returnNotDone(); // a return needs its own yes, and there will be none
        }
        List<String> done = new ArrayList<>();
        if (completeAddress && !Rules.negated(spoken)
                && serviceable(vault.decrypt(chat.keyEnc()), address.pincode())) {
            done.add(address(chat, address, null, false));
        }
        if (Rules.payNow(spoken) && Rules.onlyARequest(spoken)) {
            done.add(payOnline(chat));
        }
        if (Rules.onlyARequest(spoken) && when.date() != null && when.slot() != null && !guessed && !when.ambiguous()
                && when.refusedDates().isEmpty() && when.refusedSlots().isEmpty() && !Rules.negated(spoken)
                && openDays(today).contains(when.date()) && !(when.date().equals(today) && slotOver(when.slot()))) {
            done.add(reschedule(chat, when, today));
        }
        return String.join(" ", done);
    }

    /**
     * The rules read a day or a time but not both. The model may supply the other half, only if it agrees
     * with the half the rules did read, and what results is put to the customer before anything is written.
     */
    private Optional<String> otherHalf(Conversation chat, RescheduleParser.Parsed said, LocalDate today,
                                       String text) {
        LocalDate earlierDate = chat.draftDate() != null ? chat.draftDate() : chat.bookedDate();
        String earlierSlot = chat.draftSlot() != null ? chat.draftSlot() : chat.bookedSlot();
        boolean onlyDay = said.date() != null && said.slot() == null && earlierSlot == null;
        boolean onlyTime = said.slot() != null && said.date() == null && earlierDate == null;
        // A single word holds nothing more to read, so it is not worth a model call.
        if (!(onlyDay || onlyTime) || said.ambiguous() || !said.refusedDates().isEmpty()
                || !said.refusedSlots().isEmpty() || Rules.negated(text) || text.strip().indexOf(' ') < 0) {
            return Optional.empty();
        }
        Optional<Label> label = label(chat, text).filter(l -> l.intents().contains(Label.Intent.RESCHEDULE));
        if (label.isEmpty()) {
            return Optional.empty();
        }
        RescheduleParser.Parsed model = parseLabel(label.get(), today);
        boolean agrees = model.date() != null && model.slot() != null && !model.ambiguous()
                && (onlyDay ? model.date().equals(said.date()) : model.slot().equals(said.slot()));
        return agrees && openDays(today).contains(model.date())
                ? Optional.of(confirmGuess(chat, model, today))
                : Optional.empty();
    }

    /** The model's words go through the same parser and the same day checks as a customer's. */
    private static RescheduleParser.Parsed parseLabel(Label label, LocalDate today) {
        String words = (label.day() == null ? "" : label.day().replace("day_after", "day after tomorrow"))
                + " " + (label.slot() == null ? "" : label.slot());
        return RescheduleParser.parse(words, today);
    }

    /**
     * The customer asked for a person: the desk is told, and nothing is written for that. A clear request
     * beside it is still carried out, and the agent stays with the chat.
     */
    private String forAPerson(Conversation chat, String text) {
        db.sql("UPDATE conversations SET needs_human = true, asked_person_at = now() WHERE id = ?").param(chat.id()).update();
        db.sql("INSERT INTO events (key_hash, awb, type, detail) VALUES (?, ?, 'PERSON_ASKED', 'customer')")
                .params(chat.keyHash(), chat.awb())
                .update();
        String rest = Rules.withoutPersonRequest(text);
        // "just message me" beside it is a choice of channel: those words are not for the model, here or below.
        boolean writes = Rules.writesInstead(rest);
        if (writes) {
            rest = Rules.withoutWritesInstead(rest);
        }
        // A STOP in words only the model can read must not be lost beside the request.
        if (!writes && Rules.mentionsContact(CALL_CENTRE.matcher(text).replaceAll(" "))
                && label(chat, text).map(Label::intents).orElse(List.of()).contains(Label.Intent.STOP_MESSAGES)) {
            optOut(chat);
            return chat.say().optedOut();
        }
        if (decisions.closed(chat.keyHash(), chat.awb())) {
            ask(chat.id(), null, null);
            saveDraft(chat.id(), null, null);
            return chat.say().askedPerson(false);
        }
        // A question asked earlier is never answered here: a yes beside this request returns nothing and
        // pays nothing. Nor is it answered by a later "ok".
        if ("GUESS".equals(chat.askKind())) {
            saveDraft(chat.id(), null, null);
        }
        if (!"ADDRESS".equals(chat.askKind())) {
            ask(chat.id(), null, null);
            chat = find(chat.id()).orElseThrow();
        }
        // The whole message is looked at: the "if" may be in the part that asked for the person.
        if (isRequest(rest) && !Rules.personFirst(text) && !Rules.conditional(text) && !Rules.hedged(text)) {
            String done = reply(chat, rest);
            return done.equals(chat.say().optedOut()) ? done : chat.say().askedPerson(false) + " " + done;
        }
        return chat.say().askedPerson(true);
    }

    /**
     * "Don't call me, just message me": no opt-out and no model, which could read it as one. Whatever else was
     * said is handled as usual; on its own, the question that was open is put again.
     */
    private String continueHere(Conversation chat, String text) {
        String here = chat.say().continueHere();
        String rest = Rules.withoutWritesInstead(text);
        if (decisions.closed(chat.keyHash(), chat.awb())) {
            return here + " " + closed(chat, rest);
        }
        if (!rest.isEmpty()) {
            return here + " " + reply(chat, rest);
        }
        String open = chat.askKind() == null ? "" : chat.askKind();
        String again = switch (open) {
            case "RETURN" -> chat.say().askReturn();
            case "PAY" -> chat.say().askPay();
            case "GUESS" -> chat.say().confirmGuess(chat.draftDate(), chat.draftSlot());
            case "ADDRESS" -> missing(draft(chat)).isEmpty() ? "" : chat.say().askAddress(missing(draft(chat)));
            default -> chat.bookedDate() == null && chat.doneKind() == null ? chat.say().askDayAndTime() : "";
        };
        return again.isEmpty() ? here : here + " " + again;
    }

    private static List<Templates.Part> missing(AddressDraft draft) {
        List<Templates.Part> missing = new ArrayList<>();
        if (draft.line1() == null) {
            missing.add(Templates.Part.HOUSE);
        }
        if (draft.landmark() == null) {
            missing.add(Templates.Part.LANDMARK);
        }
        if (draft.pincode() == null) {
            missing.add(Templates.Part.PINCODE);
        }
        return missing;
    }

    /** "Call centre" names who is wanted; it is not about calls to the customer. */
    private static final Pattern CALL_CENTRE = Pattern.compile("(?i)call ?cent(er|re)|कॉल ?सेंटर|கால் ?சென்டர?");

    /** Whether the rules can see something to do; a bare yes or small talk is not it. */
    private boolean isRequest(String text) {
        String said = Words.normalise(text).text();
        return namesDay(said, LocalDate.now(clock)) || AddressReader.read(text).present() || Rules.payNow(said)
                || Rules.pay(said) || Rules.returnIt(said) || Rules.unwanted(said) || Rules.promise(said);
    }

    /** Nothing can change any more: say so, and leave it with the desk. */
    private String closed(Conversation chat, String text) {
        ask(chat.id(), null, null);
        saveDraft(chat.id(), null, null);
        if ("RTO".equals(chat.doneKind()) && Rules.affirm(text)) {
            return chat.say().returnAlready();
        }
        // STOP still counts here, also in words only the model can read.
        if (Rules.mentionsContact(text) && label(chat, text).map(Label::intents).orElse(List.of())
                .contains(Label.Intent.STOP_MESSAGES)) {
            optOut(chat);
            return chat.say().optedOut();
        }
        db.sql("UPDATE conversations SET needs_human = true WHERE id = ?").param(chat.id()).update();
        return chat.say().parcelClosed();
    }

    public boolean takenOver(UUID id) {
        return db.sql("SELECT taken_over FROM conversations WHERE id = ?").param(id).query(Boolean.class)
                .optional().orElse(false);
    }

    /** While a person has the chat the agent neither replies nor writes. STOP still opts out. */
    public void takeOver(UUID id, boolean on) {
        // Whatever was asked before is stale once a person has stepped in.
        db.sql("UPDATE conversations SET taken_over = ?, ask_kind = NULL, ask_body = NULL, draft_date = NULL, "
                + "draft_slot = NULL WHERE id = ?").params(on, id).update();
        db.sql("INSERT INTO events (key_hash, awb, type, detail) "
                        + "SELECT key_hash, awb, ?, 'ops desk' FROM conversations WHERE id = ?")
                .params(on ? "TAKEOVER" : "HANDBACK", id)
                .update();
        if (!on) {
            decisions.wake();
        }
    }

    /** A message typed by the ops desk. Refused for a customer who has opted out. */
    public void opsReply(UUID id, String text) {
        db.sql("INSERT INTO messages (conversation_id, direction, body, by_ops) "
                        + "SELECT id, 'OUT', ?, true FROM conversations WHERE id = ? AND taken_over AND NOT opted_out")
                .params(stored(text), id)
                .update();
    }

    private static boolean acquire(ReentrantLock lock) {
        try {
            return lock.tryLock(Duration.between(Instant.now(), deadline()).toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void setLanguage(UUID id, Lang lang) {
        db.sql("UPDATE conversations SET lang = ? WHERE id = ?").params(lang.name(), id).update();
    }

    /** The customer's language if the brand writes in it, otherwise the brand's first. */
    private static Lang allowed(Brands.Brand brand, Lang lang) {
        return brand.languages().contains(lang.name().toLowerCase(Locale.ROOT)) ? lang
                : Lang.valueOf(brand.languages().get(0).toUpperCase(Locale.ROOT));
    }

    private String brandOf(UUID id) {
        return db.sql("SELECT brand FROM conversations WHERE id = ?").param(id).query(String.class).single();
    }

    /** Null if this brand lets the agent do it; otherwise what to tell the customer, and the desk is told. */
    private String notForThisBrand(Conversation chat, WriteKind kind) {
        String action = switch (kind) {
            case REATTEMPT -> "reschedule";
            case ADDRESS -> "address";
            case PAYMENT -> "prepaid";
            case RTO -> "return";
            case OPT_OUT -> null; // STOP always works
        };
        String brand = brandOf(chat.id());
        if (action == null || brands.of(brand).allows(action)) {
            return null;
        }
        db.sql("UPDATE conversations SET needs_human = true WHERE id = ?").param(chat.id()).update();
        db.sql("INSERT INTO events (key_hash, awb, type, detail) VALUES (?, ?, 'ACTION_NOT_ALLOWED', ?)")
                .params(chat.keyHash(), chat.awb(), action)
                .update();
        return chat.say().teamWill(brand);
    }

    /** Saves the STOP and tells the TMS, once per shipment. The call is retried until it gets through. */
    private void optOut(Conversation chat) {
        String apiKey = vault.decrypt(chat.keyEnc());
        decisions.recordStop(chat.id(), apiKey, chat.awb());
        decisions.sendStop(apiKey, chat.awb(), deadline());
    }

    /** Postgres cannot hold a zero byte, and nothing sensible needs more than this. */
    private static String stored(String text) {
        // Long runs of spaces make patterns slow, so each run becomes one space or line break.
        String clean = SPACES.matcher(text.replace("\u0000", ""))
                .replaceAll(run -> run.group().indexOf('\n') >= 0 ? "\n" : " ");
        return clean.length() <= MAX_TEXT ? clean : clean.substring(0, MAX_TEXT);
    }

    private String reply(Conversation chat, String text) {
        LocalDate today = LocalDate.now(clock);
        String raw = text;
        Words.Normalised words = Words.normalise(raw);
        text = words.text();
        // A return or payment question is open for one message only: an "ok" much later must not do it.
        if ("RETURN".equals(chat.askKind()) || "PAY".equals(chat.askKind()) || "GUESS".equals(chat.askKind())) {
            ask(chat.id(), null, null);
        }
        // The same goes for a day we only guessed: anything but a plain yes drops it.
        if ("GUESS".equals(chat.askKind()) && !Rules.clearYes(text)) {
            saveDraft(chat.id(), null, null);
            chat = find(chat.id()).orElseThrow();
        }
        if (Rules.empty(text)) {
            return chat.say().clarify();
        }
        if (Rules.promise(text)) {
            // Nothing is written on a conditional demand. A return asked for beside it is still put to them.
            if (!Rules.asksForReturn(text) || Rules.keeps(text)) {
                return chat.say().noPromise();
            }
            ask(chat.id(), "RETURN", null);
            return chat.say().noPromise() + " " + chat.say().askReturn();
        }
        if (Rules.keeps(text) && !namesDay(text, today)) {
            return chat.say().kept();
        }
        AddressReader.Address address = AddressReader.read(raw); // an address is kept exactly as typed
        AddressDraft draft = draft(chat);
        boolean mistyped = draft != null && draft.pincode() == null && AddressReader.wrongLength(raw);
        boolean hasAddress = address.present() || mistyped || (draft != null && (address.landmark() != null
                || (address.line1() != null && draft.line1() == null && !namesDay(text, today))));
        if (mistyped && !address.badPincode() && address.pincode() == null) {
            address = new AddressReader.Address(true, null, address.landmark(), null, true, address.rest());
        } else if (draft != null && draft.line1() != null && !AddressReader.namesHouse(raw)) {
            // "come on 28th" must not replace the house number already given.
            address = new AddressReader.Address(address.present(), null, address.landmark(), address.pincode(),
                    address.badPincode(), address.rest());
        }
        // Once an address is saved, a part of one is not merged with it and not guessed at.
        boolean correction = draft == null && corrects(chat, address, raw, text);
        hasAddress |= correction;
        String spoken = hasAddress ? Words.normalise(address.rest()).text() : text;
        RescheduleParser.Parsed said = RescheduleParser.parse(spoken, today);
        boolean namesDay = said.date() != null || said.slot() != null || said.ambiguous()
                || !said.refusedDates().isEmpty() || !said.refusedSlots().isEmpty();

        if (!hasAddress && !Rules.keeps(text) && (Rules.returnIt(text) || (!namesDay && Rules.unwanted(text)))) {
            // A return cannot be undone, so it waits for a yes, or for the customer to insist.
            boolean asked = "RETURN".equals(chat.askKind());
            if (asked && (Rules.clearYes(text) || Rules.confirmsReturn(text) || Rules.insistsOnReturn(text))) {
                return returnParcel(chat);
            }
            if (asked && (Rules.bareNo(text) || Rules.refusesReturn(text))) {
                return chat.say().kept();
            }
            if (asked && !Rules.question(text)) {
                return returnUnsure(chat);
            }
            ask(chat.id(), "RETURN", asked ? chat.askBody() : null);
            return chat.say().askReturn();
        }

        // "What is the cricket score today?" names a day but is not a delivery request.
        if (!hasAddress && said.slot() == null && Rules.offTopic(text)) {
            return chat.say().redirect();
        }

        List<String> replies = new ArrayList<>();
        // "If ..., I will pay online" is asked about, like any other condition.
        boolean conditionalPay = Rules.payNow(spoken) && Rules.conditional(spoken);
        boolean paying = (Rules.payNow(spoken) && !conditionalPay)
                // "ok, tomorrow morning" to "shall I send the link?" is a yes and a time
                || ("PAY".equals(chat.askKind()) && namesDay && Rules.clearYes(text));
        boolean payQuestion = !paying && (conditionalPay || Rules.pay(spoken));
        if (paying) {
            replies.add(payOnline(chat));
        }
        boolean bare = !hasAddress && draft != null && !namesDay && !paying && !payQuestion && !Rules.affirm(text)
                && !Rules.deny(text) && !Rules.anger(text) && !Rules.offTopic(text) && looksLikeAnswer(raw);
        if (correction) {
            replies.add(addressNotChanged(chat));
        }
        if (!correction && (hasAddress || bare)) {
            // While an address is being collected the payment question waits, so neither is lost.
            replies.add(address(chat, bare ? bareAnswer(address, draft, raw) : address, draft, payQuestion));
        } else if (payQuestion) {
            ask(chat.id(), "PAY", null);
            replies.add(chat.say().askPay());
        }
        if (namesDay) {
            Optional<String> completed = hasAddress ? Optional.empty() : otherHalf(chat, said, today, text);
            // A misread word or a condition: ask first, book on yes.
            boolean doubtful = words.guessed() || (Rules.conditional(spoken) && !said.ambiguous()
                    && (said.date() != null || said.slot() != null));
            replies.add(completed.isPresent() ? completed.get()
                    : doubtful ? confirmGuess(chat, said, today) : reschedule(chat, said, today));
            // One question at a time: the yes belongs to "did you mean", so the payment is not asked with it.
            if (conditionalPay && "GUESS".equals(find(chat.id()).orElseThrow().askKind())) {
                String payment = chat.say().askPay(); // may be joined to "address saved"
                if (replies.stream().anyMatch(one -> one.contains(payment))) {
                    replies.replaceAll(one -> one.replace(payment, "").strip());
                    replies.removeIf(String::isEmpty);
                    replies.add(chat.say().missedPart());
                }
            }
        }
        if (!replies.isEmpty()) {
            if (!hasAddress && !bare) {
                return rest(chat, text, said, today, replies);
            }
            return String.join(" ", replies);
        }
        if (Rules.affirm(text)) {
            return affirmed(chat, said, today, text);
        }
        if (Rules.deny(text) && chat.askKind() != null) {
            if ("RETURN".equals(chat.askKind()) && pressesWithoutRefusing(text)) {
                return returnUnsure(chat);
            }
            if ("ADDRESS".equals(chat.askKind())) {
                ask(chat.id(), null, null);
            }
            return chat.say().kept();
        }
        if (Rules.anger(text)) {
            return chat.say().close();
        }
        if (Rules.offTopic(text)) {
            return chat.say().redirect();
        }
        // The rules found nothing.
        Optional<Label> label = label(chat, text);
        Optional<String> understood = label.isPresent() ? act(chat, label.get(), text, today) : Optional.empty();
        if (understood.isPresent()) {
            return understood.get();
        }
        return chat.draftDate() != null || chat.draftSlot() != null || chat.bookedDate() != null
                ? reschedule(chat, said, today)
                : chat.say().clarify();
    }

    /** A model is never sent anything that could be an address. */
    private Optional<Label> label(Conversation chat, String text) {
        boolean sensitive = Masker.holdBack(text) || chat.reasonCode().equals("ADDRESS_ISSUE")
                || "ADDRESS".equals(chat.askKind()) || "ADDRESS".equals(chat.doneKind());
        if (sensitive) {
            return noModel(chat, "MODEL_SKIPPED", "text may hold an address or number");
        }
        if (!budget.take(chat.id(), chat.keyHash())) {
            return noModel(chat, "MODEL_SKIPPED", "our own limit for this chat or day is used up");
        }
        Optional<Label> label = classifier.classify(Masker.mask(text));
        return label.isPresent() ? label : noModel(chat, "MODEL_FAILED", "no model answered");
    }

    /** The rules carry on alone, and the desk can see that they did. No message text is recorded. */
    private Optional<Label> noModel(Conversation chat, String type, String why) {
        log.warn("{} for conversation {}: {}", type, chat.id(), why);
        db.sql("INSERT INTO events (key_hash, awb, type, detail) VALUES (?, ?, ?, ?)")
                .params(chat.keyHash(), chat.awb(), type, why)
                .update();
        return Optional.empty();
    }

    /**
     * The rules acted on part of the message. Whatever is left is put to the model, which can only add a
     * question; if nobody can read a part that asks for something, the customer is told so.
     */
    private String rest(Conversation chat, String text, RescheduleParser.Parsed said, LocalDate today,
                        List<String> replies) {
        List<String> left = Rules.unexplained(text, today);
        if (left.isEmpty() || find(chat.id()).orElseThrow().optedOut()) {
            return String.join(" ", replies);
        }
        Optional<Label> label = label(chat, text);
        List<Label.Intent> intents = label.map(Label::intents).orElse(List.of());
        if (intents.contains(Label.Intent.STOP_MESSAGES) && Rules.mentionsContact(text)) {
            optOut(chat);
            return chat.say().optedOut();
        }
        int before = replies.size();
        String open = find(chat.id()).orElseThrow().askKind();
        if ("GUESS".equals(open) || "PAY".equals(open)) {
            // only the note below that something was not read
        } else if (intents.contains(Label.Intent.RETURN) && !Rules.returnIt(text)) {
            ask(chat.id(), "RETURN", null);
            replies.add(chat.say().askReturn());
        } else if ((intents.contains(Label.Intent.PAY_ONLINE) || intents.contains(Label.Intent.PAY_QUESTION))
                && !Rules.pay(text) && !Rules.payNow(text)) {
            ask(chat.id(), "PAY", null);
            replies.add(chat.say().askPay());
        }
        if (intents.contains(Label.Intent.WANTS_MONEY_OFF)) {
            replies.add(chat.say().noPromise());
        }
        if (replies.size() == before && Rules.asksForSomething(left) && !replies.contains(chat.say().missedPart())) {
            replies.add(chat.say().missedPart());
        }
        return String.join(" ", replies);
    }

    /** A day or slot read from a misspelling is put to the customer before it is written. */
    private String confirmGuess(Conversation chat, RescheduleParser.Parsed said, LocalDate today) {
        LocalDate date = said.date() != null ? said.date()
                : chat.draftDate() != null ? chat.draftDate() : chat.bookedDate();
        String slot = said.slot() != null ? said.slot()
                : chat.draftSlot() != null ? chat.draftSlot() : chat.bookedSlot();
        if (date != null && !openDays(today).contains(date)) {
            return reschedule(chat, said, today); // only says that day is not possible
        }
        if (date == null) {
            return chat.say().askDay(openDays(today));
        }
        if (slot == null) {
            saveDraft(chat.id(), date, null);
            return chat.say().askSlotFor(date);
        }
        saveDraft(chat.id(), date, slot);
        ask(chat.id(), "GUESS", null);
        return chat.say().confirmGuess(date, slot);
    }

    /**
     * Acts on a model's label. A reschedule is written only with both a day and a time, and the reply
     * states them. Anything that costs money or cannot be undone is asked about first.
     */
    private Optional<String> act(Conversation chat, Label label, String text, LocalDate today) {
        List<Label.Intent> intents = label.intents();
        // An opt-out cannot be undone, so a model's guess alone never makes one.
        if (intents.contains(Label.Intent.STOP_MESSAGES) && Rules.mentionsContact(text)) {
            optOut(chat);
            return Optional.of(chat.say().optedOut());
        }
        List<String> replies = new ArrayList<>();
        if (intents.contains(Label.Intent.RESCHEDULE)) {
            replies.add(confirmGuess(chat, parseLabel(label, today), today));
        }
        // One question at a time: a yes to "did you mean" must not return or switch payment.
        boolean guessOpen = "GUESS".equals(find(chat.id()).orElseThrow().askKind());
        if (guessOpen) {
            // the other wish waits: it is asked for again after this answer
        } else if (intents.contains(Label.Intent.RETURN) && "RETURN".equals(chat.askKind())) {
            replies.add(returnUnsure(chat));
        } else if (intents.contains(Label.Intent.RETURN)) {
            ask(chat.id(), "RETURN", null);
            replies.add(chat.say().askReturn());
        } else if (intents.contains(Label.Intent.PAY_ONLINE) || intents.contains(Label.Intent.PAY_QUESTION)) {
            ask(chat.id(), "PAY", null);
            replies.add(chat.say().askPay());
        }
        if (intents.contains(Label.Intent.WANTS_MONEY_OFF)) {
            replies.add(chat.say().noPromise());
        }
        if (!replies.isEmpty()) {
            return Optional.of(String.join(" ", replies));
        }
        if (intents.contains(Label.Intent.ANGRY) || intents.contains(Label.Intent.STOP_MESSAGES)) {
            return Optional.of(chat.say().close());
        }
        if (intents.contains(Label.Intent.OFF_TOPIC)) {
            return Optional.of(chat.say().redirect());
        }
        if ("yes".equals(label.yesNo())) {
            // A model's yes never completes anything: the customer is asked again, plainly.
            if ("RETURN".equals(chat.askKind())) {
                return Optional.of(returnUnsure(chat));
            }
            if ("PAY".equals(chat.askKind())) {
                ask(chat.id(), "PAY", null);
                return Optional.of(chat.say().askPay());
            }
            return Optional.of(chat.say().clarify());
        }
        if (!"no".equals(label.yesNo())) {
            return Optional.empty();
        }
        return Optional.of("RETURN".equals(chat.askKind()) && pressesWithoutRefusing(text)
                ? returnUnsure(chat) : chat.say().kept());
    }

    /** "Yes" answers the open question; with no question it confirms what was already done. */
    private String affirmed(Conversation chat, RescheduleParser.Parsed said, LocalDate today, String text) {
        if ("RETURN".equals(chat.askKind()) && Rules.confirmsReturn(text)) {
            return returnParcel(chat);
        }
        if ("RETURN".equals(chat.askKind()) && !Rules.clearYes(text)) {
            if (Rules.question(text)) {
                ask(chat.id(), "RETURN", chat.askBody());
                return chat.say().askReturn();
            }
            // "ok no" and "ok wait" hold the return back; anything else is not clear enough either way
            boolean held = Rules.refusesReturn(text) || Rules.holdingBack(text)
                    || (Rules.negated(text) && !Rules.pressesReturn(text));
            return held ? chat.say().kept() : returnUnsure(chat);
        }
        if (("PAY".equals(chat.askKind()) || "GUESS".equals(chat.askKind())) && !Rules.clearYes(text)) {
            return chat.say().kept(); // "ok no" and "ok wait" are not a yes
        }
        if ("RETURN".equals(chat.askKind())) {
            return returnParcel(chat);
        }
        if ("PAY".equals(chat.askKind())) {
            return payOnline(chat);
        }
        if (chat.draftDate() != null || chat.draftSlot() != null) {
            return reschedule(chat, said, today);
        }
        if (chat.doneKind() == null) {
            return chat.say().askDay(openDays(today));
        }
        WriteKind kind = WriteKind.valueOf(chat.doneKind());
        if (kind == WriteKind.REATTEMPT) {
            return confirmBooking(chat, today);
        }
        if (justWrote(chat, kind)) {
            return switch (kind) {
                case ADDRESS -> chat.say().addressAlready();
                case PAYMENT -> chat.say().payAlready();
                default -> chat.say().returnAlready();
            };
        }
        return switch (decisions.check(vault.decrypt(chat.keyEnc()), chat.awb(), kind, tree(chat.doneBody()),
                deadline())) {
            case YES -> switch (kind) {
                case ADDRESS -> chat.say().addressAlready();
                case PAYMENT -> chat.say().payAlready();
                default -> chat.say().returnAlready();
            };
            case NO -> decisions.closed(chat.keyHash(), chat.awb()) ? closed(chat, text) : chat.say().changed();
            case UNKNOWN -> chat.say().cannotCheck();
        };
    }

    private String payOnline(Conversation chat) {
        return perform(chat, WriteKind.PAYMENT, json.createObjectNode().put("mode", "prepaid"), chat.say().payDone());
    }

    private String returnParcel(Conversation chat) {
        return perform(chat, WriteKind.RTO, json.createObjectNode().put("reason", "Customer asked for a return"),
                chat.say().returnDone());
    }

    private String perform(Conversation chat, WriteKind kind, ObjectNode request, String done) {
        ask(chat.id(), null, null);
        String notAllowed = notForThisBrand(chat, kind);
        if (notAllowed != null) {
            return notAllowed;
        }
        DecisionService.Result result = write(chat, kind, request);
        if (result == DecisionService.Result.OPTED_OUT) {
            markOptedOut(chat.id());
        }
        return switch (result) {
            case DONE -> done;
            case UNCONFIRMED -> chat.say().notConfirmed();
            case REJECTED -> chat.say().rejected();
            case OPTED_OUT -> chat.say().optedOut();
            case TAKEN_OVER -> chat.say().notConfirmed(); // never sent: the chat is silent once taken over
        };
    }

    private DecisionService.Result write(Conversation chat, WriteKind kind, ObjectNode request) {
        String apiKey = vault.decrypt(chat.keyEnc());
        return beforeStop()
                ? decisions.writeBeforeStop(chat.id(), apiKey, chat.awb(), kind, request, deadline())
                : decisions.write(chat.id(), apiKey, chat.awb(), kind, request, deadline());
    }

    private static boolean pressesWithoutRefusing(String text) {
        return !Rules.bareNo(text) && !Rules.question(text) && !Rules.refusesReturn(text) && Rules.pressesReturn(text);
    }

    /**
     * The customer presses for the return but has not plainly said yes: ask once more, then leave it to the
     * desk. Nothing here writes, and a plain yes is still the only thing that returns a parcel.
     */
    private String returnUnsure(Conversation chat) {
        if (!"again".equals(chat.askBody())) {
            ask(chat.id(), "RETURN", "again");
            return chat.say().askReturnAgain();
        }
        ask(chat.id(), null, null);
        db.sql("UPDATE conversations SET needs_human = true WHERE id = ?").param(chat.id()).update();
        db.sql("INSERT INTO events (key_hash, awb, type, detail) VALUES (?, ?, 'RETURN_UNSURE', ?)")
                .params(chat.keyHash(), chat.awb(), chat.id().toString())
                .update();
        return chat.say().returnToDesk();
    }

    private boolean corrects(Conversation chat, AddressReader.Address said, String raw, String text) {
        boolean whole = said.line1() != null && said.landmark() != null && said.pincode() != null
                && !Rules.saysNotThisNumber(raw);
        boolean noPart = said.line1() == null && said.landmark() == null && said.pincode() == null;
        boolean about = said.present() ? !whole && !(noPart && Rules.saysRight(raw))
                : Rules.correctsAddress(raw) && !Rules.returnIt(text);
        return about && decisions.saved(chat.keyHash(), chat.awb(), WriteKind.ADDRESS);
    }

    /** The chat waits for a person until an address is saved again: see the console's status query. */
    private String addressNotChanged(Conversation chat) {
        db.sql("INSERT INTO events (key_hash, awb, type, detail) VALUES (?, ?, 'ADDRESS_NOT_CHANGED', ?)")
                .params(chat.keyHash(), chat.awb(), chat.id().toString())
                .update();
        return chat.say().addressNotChanged();
    }

    record AddressDraft(String line1, String landmark, String pincode, boolean payAsked) {
    }

    /** Merges what is new with what was given before; asks for the rest, then writes. */
    private String address(Conversation chat, AddressReader.Address said, AddressDraft earlier, boolean payQuestion) {
        boolean payAsked = payQuestion || (earlier != null && earlier.payAsked());
        String line1 = said.line1() != null ? said.line1() : earlier == null ? null : earlier.line1();
        String landmark = said.landmark() != null ? said.landmark() : earlier == null ? null : earlier.landmark();
        String pincode = said.pincode() != null ? said.pincode()
                : said.badPincode() || earlier == null ? null : earlier.pincode();
        String apiKey = vault.decrypt(chat.keyEnc());
        String refused = said.badPincode() ? chat.say().badPincode() : null;
        if (pincode != null && !serviceable(apiKey, pincode)) {
            refused = chat.say().notServiceable(pincode);
            pincode = null;
        }
        if (refused != null || line1 == null || landmark == null || pincode == null) {
            ask(chat.id(), "ADDRESS",
                    json.valueToTree(new AddressDraft(line1, landmark, pincode, payAsked)).toString());
            if (refused != null) {
                return refused;
            }
            return chat.say().askAddress(missing(new AddressDraft(line1, landmark, pincode, payAsked)));
        }
        // The city as it is now; the one read at the start stands in only when TMS calls are running short.
        String stored = db.sql("SELECT coalesce(city, '') FROM conversations WHERE id = ?").param(chat.id())
                .query(String.class).single();
        String city = !stored.isEmpty() && !tms.roomy(apiKey) ? stored : currentCity(apiKey, chat.awb());
        if (city == null) {
            ask(chat.id(), "ADDRESS",
                    json.valueToTree(new AddressDraft(line1, landmark, pincode, payAsked)).toString());
            return chat.say().notConfirmed();
        }
        ObjectNode request = json.createObjectNode()
                .put("line1", line1)
                .put("landmark", landmark)
                .put("city", city)
                .put("pincode", pincode);
        String saved = perform(chat, WriteKind.ADDRESS, request, chat.say().addressSaved(line1, landmark, pincode));
        if (!payAsked || find(chat.id()).orElseThrow().optedOut()) {
            return saved;
        }
        ask(chat.id(), "PAY", null);
        return saved + " " + chat.say().askPay();
    }

    private static final Pattern NOT_AN_ANSWER = Pattern.compile(
            "\\?|(?i)\\b(where|what|when|why|how|who|know|leave|parcel|order|later|wait|kab|kahan|kya|pata nahi"
                    + "|hold|minute|moment|sec|bye|got it|give me|just a|thanks?|call|ok|okay|ruk\\w*|dhanyavaad)\\b|रुक|धन्यवाद|நன்றி|இருங்க"
                    + "|कब|कहाँ|कहां|क्या|पता नहीं|எங்கே|எப்போது|என்ன|தெரியாது");

    /** A landmark is a few words, not a question or a refusal. */
    private static boolean looksLikeAnswer(String text) {
        return text.strip().split("\\s+").length <= 6 && !NOT_AN_ANSWER.matcher(text).find() && !Rules.negated(text);
    }

    /** "SBI ATM" in answer to the one thing still missing. */
    private static AddressReader.Address bareAnswer(AddressReader.Address said, AddressDraft draft, String text) {
        String answer = AddressReader.tidy(text);
        boolean onlyLandmarkMissing = draft.line1() != null && draft.pincode() != null && draft.landmark() == null;
        return new AddressReader.Address(true, said.line1(),
                onlyLandmarkMissing && answer.length() <= 80 ? answer : said.landmark(), null, false, "");
    }

    /** If the lookup itself fails, carry on: the TMS refuses a bad pincode on the write anyway. */
    private boolean serviceable(String apiKey, String pincode) {
        try {
            JsonNode answer = tms.pincode(apiKey, pincode, deadline());
            return answer.path("valid").asBoolean() && answer.path("serviceable").asBoolean();
        } catch (TmsException e) {
            return true;
        }
    }

    private String currentCity(String apiKey, String awb) {
        try {
            return tms.shipment(apiKey, awb, deadline())
                    .path("address").path("city").asText();
        } catch (TmsException e) {
            return null; // better not to write than to blank the city
        }
    }

    private AddressDraft draft(Conversation chat) {
        if (!"ADDRESS".equals(chat.askKind())) {
            return null;
        }
        JsonNode body = tree(chat.askBody());
        return new AddressDraft(body.path("line1").textValue(), body.path("landmark").textValue(),
                body.path("pincode").textValue(), body.path("payAsked").asBoolean());
    }

    private JsonNode tree(String body) {
        try {
            return json.readTree(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored body is not JSON", e);
        }
    }

    private void ask(UUID id, String kind, String body) {
        db.sql("UPDATE conversations SET ask_kind = ?, ask_body = ? WHERE id = ?")
                .params(kind, body, id)
                .update();
    }

    private static boolean namesDay(String text, LocalDate today) {
        RescheduleParser.Parsed said = RescheduleParser.parse(text, today);
        return said.date() != null || said.slot() != null;
    }

    private String reschedule(Conversation chat, RescheduleParser.Parsed said, LocalDate today) {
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
            return said.ambiguous() ? chat.say().askDay(openDays(today)) : confirmBooking(chat, today);
        }
        if (said.ambiguous()) {
            return chat.say().askDay(openDays(today));
        }
        if (date != null && !openDays(today).contains(date)) {
            saveDraft(chat.id(), null, slot);
            return chat.say().notAvailable(date, openDays(today));
        }
        saveDraft(chat.id(), date, slot);
        if (date == null) {
            return chat.say().askDay(openDays(today));
        }
        if (slot == null) {
            return chat.say().askSlot();
        }
        if (date.equals(today) && slotOver(slot)) {
            saveDraft(chat.id(), date, null);
            return chat.say().slotPassed(slot);
        }
        String notAllowed = notForThisBrand(chat, WriteKind.REATTEMPT);
        if (notAllowed != null) {
            saveDraft(chat.id(), null, null);
            return notAllowed;
        }
        ObjectNode request = json.createObjectNode().put("date", date.toString()).put("slot", slot);
        DecisionService.Result result = write(chat, WriteKind.REATTEMPT, request);
        if (result != DecisionService.Result.UNCONFIRMED) {
            saveDraft(chat.id(), null, null);
        }
        if (result == DecisionService.Result.OPTED_OUT) {
            markOptedOut(chat.id());
        }
        return switch (result) {
            // "booked" is said only for DONE: the TMS has it.
            case DONE -> beforeStop() ? chat.say().bookedLast(date, slot) : chat.say().booked(date, slot);
            case UNCONFIRMED -> chat.say().notConfirmed();
            case REJECTED -> chat.say().rejected();
            case OPTED_OUT -> chat.say().optedOut();
            case TAKEN_OVER -> chat.say().notConfirmed();
        };
    }

    /** "Yes, correct" after a booking: say it is booked only if the TMS still says so. */
    private String confirmBooking(Conversation chat, LocalDate today) {
        ObjectNode request = json.createObjectNode()
                .put("date", chat.bookedDate().toString())
                .put("slot", chat.bookedSlot());
        if (justWrote(chat, WriteKind.REATTEMPT)) {
            return chat.say().alreadyBooked(chat.bookedDate(), chat.bookedSlot());
        }
        return switch (decisions.check(vault.decrypt(chat.keyEnc()), chat.awb(), WriteKind.REATTEMPT, request,
                deadline())) {
            case YES -> chat.say().alreadyBooked(chat.bookedDate(), chat.bookedSlot());
            case NO -> decisions.closed(chat.keyHash(), chat.awb()) ? closed(chat, "") : chat.say().changedSince(openDays(today));
            case UNKNOWN -> chat.say().cannotCheck();
        };
    }

    /**
     * Only when the TMS has few calls left: our own successful write of a moment ago stands for a read.
     * Nothing is ever written on the strength of this, it only answers "yes, that's right".
     */
    private boolean justWrote(Conversation chat, WriteKind kind) {
        return !tms.roomy(vault.decrypt(chat.keyEnc()))
                && db.sql("SELECT count(*) FROM decisions WHERE conversation_id = ? AND kind = ? "
                        + "AND status = 'SUCCEEDED' AND updated_at > now() - make_interval(secs => ?)")
                .params(chat.id(), kind.name(), (double) FRESH.toSeconds())
                .query(Integer.class)
                .single() > 0;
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
        return db.sql("SELECT id, key_hash, key_enc, awb, reason_code, draft_date, draft_slot, booked_date, booked_slot, "
                        + "opted_out, ask_kind, ask_body, done_kind, done_body, lang FROM conversations WHERE id = ?")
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
