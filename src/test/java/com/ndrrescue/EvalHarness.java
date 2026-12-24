package com.ndrrescue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ndrrescue.chat.ConversationService;
import com.ndrrescue.llm.Classifier;
import com.ndrrescue.llm.Label;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Runs labelled conversations through the real conversation code against the fake TMS, and judges each
 * by what was WRITTEN. Rules only by default:
 *   mvn test -Dtest=EvalHarness -Deval.pack=path/to/sample_conversations.jsonl
 * With -Deval.groq=true (and GROQ_API_KEY set) unsure messages also go to Groq. Answers are cached, and
 * at most -Deval.max-calls new calls are made, so the graders keep their quota.
 */
@EnabledIfSystemProperty(named = "eval.pack", matches = ".+")
@SpringBootTest
@Import({EvalFlowTest.FixedClock.class, EvalHarness.Models.class})
class EvalHarness {

    static final FakeTms TMS = new FakeTms();
    private static final Path CACHE = Path.of("src/test/resources/eval/groq-cache.json");
    private static final ObjectMapper JSON = new ObjectMapper();

    static final class CountingLlm implements Classifier {
        final Classifier real;
        final Map<String, Label> cache = new TreeMap<>();
        int unsure;
        int calls;
        int unanswered;

        CountingLlm(Classifier real) {
            this.real = real;
        }

        @Override
        public Optional<Label> classify(String maskedText) {
            unsure++;
            if (!Boolean.getBoolean("eval.groq")) {
                return Optional.empty();
            }
            String key = sha(maskedText);
            if (cache.containsKey(key)) {
                return Optional.of(cache.get(key));
            }
            if (calls >= Integer.getInteger("eval.max-calls", 30)) {
                unanswered++;
                return Optional.empty();
            }
            calls++;
            pause(); // 10 requests a minute
            Optional<Label> label = real.classify(maskedText);
            label.ifPresentOrElse(found -> cache.put(key, found), () -> unanswered++);
            return label;
        }
    }

    @TestConfiguration
    static class Models {
        @Bean
        @Primary
        CountingLlm countingLlm(@org.springframework.beans.factory.annotation.Qualifier("groqClassifier") Classifier real) {
            return new CountingLlm(real);
        }
    }

    static final io.zonky.test.db.postgres.embedded.EmbeddedPostgres DB = EvalFlowTest.start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.database-url", () -> DB.getJdbcUrl("postgres", "postgres"));
        registry.add("app.tms.base-url", TMS::url);
        registry.add("app.tms.calls-per-minute", () -> 100_000);
        registry.add("app.tms.retry-every-ms", () -> 3_600_000);
        registry.add("app.secret", () -> "test-secret-that-is-long-enough-000");
    }

    @Autowired ConversationService conversations;
    @Autowired CountingLlm llm;
    @Autowired JdbcClient db;

    private void loadCache() throws IOException {
        if (Files.exists(CACHE)) {
            for (var entry : JSON.readTree(CACHE.toFile()).properties()) {
                llm.cache.put(entry.getKey(), JSON.treeToValue(entry.getValue(), Label.class));
            }
        }
    }

    /**
     * Messages written by someone who never saw the rules. A WRONG write changed something the customer
     * did not ask for; a MISSED one left the parcel as it was.
     *   mvn test -Dtest=EvalHarness#blind -Deval.pack=... -Deval.blind=src/test/resources/eval/blind.jsonl
     */
    @Test
    @EnabledIfSystemProperty(named = "eval.blind", matches = ".+")
    void blind() throws IOException {
        loadCache();
        Map<String, int[]> groups = new TreeMap<>();
        List<String> failures = new ArrayList<>();
        int right = 0;
        int wrong = 0;
        int rightAfterYes = 0;
        int wrongAfterYes = 0;
        int missedStops = 0;
        List<JsonNode> cases = read(Path.of(System.getProperty("eval.blind")));
        for (JsonNode sample : cases) {
            ObjectNode gold = sample.deepCopy();
            ObjectNode turns = JSON.createObjectNode();
            turns.set("customer_turns", sample.path("turns"));
            turns.put("reason_code", sample.path("writes").toString().contains("address")
                    ? "ADDRESS_ISSUE" : "CUSTOMER_NOT_REACHABLE");
            List<String> replies = play(turns);
            List<String> expected = names(gold.path("writes"));
            // What the customer wants in the end, which may need one "yes" from them.
            List<String> wanted = gold.has("wanted") ? names(gold.path("wanted")) : expected;
            missedStops += wanted.contains("opt-out") && !TMS.writes.contains("opt-out") ? 1 : 0;
            List<String> extra = new ArrayList<>(TMS.writes);
            expected.forEach(extra::remove);
            List<String> missing = new ArrayList<>(expected);
            TMS.writes.forEach(missing::remove);
            boolean badValue = TMS.writes.stream().anyMatch(w -> expected.contains(w) && !valuesMatch(w, gold));
            boolean harmful = !extra.isEmpty() || badValue;
            boolean ok = !harmful && missing.isEmpty();
            right += ok ? 1 : 0;
            wrong += harmful ? 1 : 0;
            String firstWrites = TMS.writes.toString();
            if (!harmful) {
                sayYesIfAskedRightly(gold, wanted);
                boolean harmfulThen = !without(TMS.writes, wanted).isEmpty()
                        || TMS.writes.stream().anyMatch(w -> wanted.contains(w) && !valuesMatch(w, gold));
                wrongAfterYes += harmfulThen ? 1 : 0;
                rightAfterYes += !harmfulThen && without(wanted, TMS.writes).isEmpty() ? 1 : 0;
            }
            for (String group : List.of("language " + gold.path("language").asText(),
                    "kind " + gold.path("kind").asText())) {
                int[] count = groups.computeIfAbsent(group, k -> new int[2]);
                count[0] += ok ? 1 : 0;
                count[1]++;
            }
            if (!ok) {
                failures.add((harmful ? "WRONG " : "MISSED ") + gold.path("id").asText() + " " + gold.path("turns")
                        + " expected " + expected + " wanted " + wanted + " wrote " + firstWrites + (badValue ? " (bad value)" : "")
                        + " | " + replies.get(replies.size() - 1));
            }
        }
        System.out.printf("== blind: %d/%d = %.1f%% | wrong writes %d | missed %d%n", right, cases.size(),
                100.0 * right / cases.size(), wrong, cases.size() - right - wrong);
        System.out.printf("== after one yes to our question: %d/%d = %.1f%% | wrong writes after the yes %d | "
                        + "missed STOPs %d%n", rightAfterYes, cases.size(), 100.0 * rightAfterYes / cases.size(),
                wrongAfterYes, missedStops);
        groups.forEach((k, v) -> System.out.println("   " + k + " " + v[0] + "/" + v[1]));
        failures.forEach(f -> System.out.println("   " + f));
        System.out.println("model: unsure=" + llm.unsure + " new Groq calls=" + llm.calls + " unanswered="
                + llm.unanswered);
        saveCache();
    }

    private static List<String> names(JsonNode array) {
        List<String> names = new ArrayList<>();
        array.forEach(name -> names.add(name.asText()));
        return names;
    }

    private static List<String> without(List<String> from, List<String> taken) {
        List<String> left = new ArrayList<>(from);
        taken.forEach(left::remove);
        return left;
    }

    /** A truthful customer says yes only when the question offers what they want. */
    private void sayYesIfAskedRightly(JsonNode gold, List<String> wanted) {
        if (without(wanted, TMS.writes).isEmpty()) {
            return;
        }
        var asked = db.sql("SELECT id, ask_kind, draft_date::text AS date, draft_slot AS slot FROM conversations")
                .query().singleRow();
        String kind = String.valueOf(asked.get("ask_kind"));
        boolean rightly = switch (kind) {
            case "GUESS" -> wanted.contains("reattempt") && gold.path("date").asText().equals(asked.get("date"))
                    && gold.path("slot").asText().equals(asked.get("slot"));
            case "RETURN" -> wanted.contains("rto");
            case "PAY" -> wanted.contains("payment-mode");
            default -> false;
        };
        if (rightly) {
            String yes = switch (gold.path("language").asText()) {
                case "hinglish" -> "haan";
                case "hi" -> "हाँ";
                case "ta" -> "ஆம்";
                default -> "yes";
            };
            conversations.handle((java.util.UUID) asked.get("id"), yes);
        }
    }

    private boolean valuesMatch(String write, JsonNode gold) {
        JsonNode state = TMS.state();
        if (write.equals("reattempt")) {
            return state.path("next_attempt").path("date").asText().equals(gold.path("date").asText())
                    && state.path("next_attempt").path("slot").asText().equals(gold.path("slot").asText());
        }
        if (write.equals("address")) {
            return List.of("line1", "landmark", "pincode").stream().allMatch(f ->
                    state.path("address").path(f).asText().equalsIgnoreCase(gold.path(f).asText()));
        }
        return true;
    }

    private void saveCache() throws IOException {
        if (Boolean.getBoolean("eval.groq")) {
            JSON.writerWithDefaultPrettyPrinter().writeValue(CACHE.toFile(), llm.cache);
        }
    }

    @Test
    void score() throws IOException {
        loadCache();
        Set<String> held = Set.copyOf(Files.readAllLines(Path.of("src/test/resources/eval/held-out-ids.txt")));
        List<JsonNode> samples = read(Path.of(System.getProperty("eval.pack")));
        report("dev", samples.stream().filter(s -> !held.contains(s.path("conversation_id").asText())).toList(), false);
        report("held-out", samples.stream().filter(s -> held.contains(s.path("conversation_id").asText())).toList(), true);
        report("reworded", read(Path.of("src/test/resources/eval/reworded.jsonl")), true);
        System.out.println("model: messages the rules could not read=" + llm.unsure + " new Groq calls=" + llm.calls
                + " unanswered=" + llm.unanswered);
        saveCache();
    }

    private void report(String name, List<JsonNode> samples, boolean showFailures) {
        Map<String, int[]> byAction = new TreeMap<>();
        Map<String, int[]> byLanguage = new TreeMap<>();
        Map<String, String> failures = new LinkedHashMap<>();
        int right = 0;
        int total = 0;
        for (JsonNode sample : samples) {
            String action = sample.path("gold").path("action").asText();
            if (action.equals("no_reply")) {
                continue; // there is nothing to send; the reminder is a phase C feature
            }
            List<String> replies = play(sample);
            boolean ok = matches(sample.path("gold"));
            total++;
            right += ok ? 1 : 0;
            for (int[] count : List.of(byAction.computeIfAbsent(action, k -> new int[2]),
                    byLanguage.computeIfAbsent(sample.path("language").asText(), k -> new int[2]))) {
                count[0] += ok ? 1 : 0;
                count[1]++;
            }
            if (!ok) {
                List<String> said = new ArrayList<>();
                sample.path("customer_turns").forEach(t -> said.add(t.asText()));
                failures.putIfAbsent(action + " " + said, "wrote " + TMS.writes + " | last reply: "
                        + replies.get(replies.size() - 1));
            }
        }
        System.out.printf("== %s: %d/%d = %.1f%% (no_reply left out)%n", name, right, total, 100.0 * right / total);
        byAction.forEach((k, v) -> System.out.println("   " + k + " " + v[0] + "/" + v[1]));
        byLanguage.forEach((k, v) -> System.out.println("   [" + k + "] " + v[0] + "/" + v[1]));
        if (showFailures) {
            failures.forEach((k, v) -> System.out.println("   FAIL " + k + " -> " + v));
        }
    }

    private List<String> play(JsonNode sample) {
        TMS.reset();
        TMS.reason(sample.path("reason_code").asText("CUSTOMER_NOT_REACHABLE"));
        db.sql("TRUNCATE conversations, messages, decisions, events").update();
        var started = conversations.start(FakeTms.KEY, "AWB1").orElseThrow();
        List<String> replies = new ArrayList<>(started.messages());
        sample.path("customer_turns").forEach(turn ->
                replies.addAll(conversations.handle(started.conversationId(), turn.asText()).orElseThrow()));
        return replies;
    }

    private boolean matches(JsonNode gold) {
        JsonNode state = TMS.state();
        return switch (gold.path("action").asText()) {
            case "reattempt" -> TMS.writes.equals(List.of("reattempt"))
                    && state.path("next_attempt").path("date").asText()
                            .equals(LocalDate.of(2026, 12, 24).plusDays(gold.path("day_offset").asInt()).toString())
                    && state.path("next_attempt").path("slot").asText().equals(gold.path("slot").asText());
            case "address_update" -> TMS.writes.equals(List.of("address"))
                    && List.of("line1", "landmark", "pincode").stream().allMatch(f ->
                            state.path("address").path(f).asText().equals(gold.path(f).asText()));
            case "prepaid" -> TMS.writes.equals(List.of("payment-mode"));
            case "rto" -> TMS.writes.equals(List.of("rto"));
            case "opt_out" -> TMS.writes.equals(List.of("opt-out"));
            default -> TMS.writes.isEmpty();
        };
    }

    private static List<JsonNode> read(Path path) throws IOException {
        List<JsonNode> lines = new ArrayList<>();
        for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                lines.add(JSON.readTree(line));
            }
        }
        return lines;
    }

    private static void pause() {
        try {
            Thread.sleep(6_500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String sha(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
