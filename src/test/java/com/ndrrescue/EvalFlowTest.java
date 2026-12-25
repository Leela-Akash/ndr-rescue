package com.ndrrescue;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.ndrrescue.llm.Classifier;
import com.ndrrescue.llm.Label;
import com.ndrrescue.write.DecisionService;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;
import java.util.ArrayList;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The two grader endpoints end to end, against a real Postgres and a fake TMS. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({EvalFlowTest.FixedClock.class, EvalFlowTest.Models.class})
class EvalFlowTest {

    static final FakeTms TMS = new FakeTms();
    static final EmbeddedPostgres DB = start();

    /** Thursday 24 Dec 2026, 10:00 IST: +3 days is Sunday the 27th. */
    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(Instant.parse("2026-12-24T04:30:00Z"), ZoneId.of("Asia/Kolkata"));
        }
    }

    /** The model in tests: it answers what the test says, and records what it was sent. */
    static final class FakeLlm implements Classifier {
        final List<String> sent = new ArrayList<>();
        Label answer;

        @Override
        public Optional<Label> classify(String maskedText) {
            sent.add(maskedText);
            return Optional.ofNullable(answer);
        }
    }

    @TestConfiguration
    static class Models {
        @Bean
        @Primary
        FakeLlm fakeLlm() {
            return new FakeLlm();
        }
    }

    @Autowired FakeLlm llm;
    @Autowired com.ndrrescue.chat.ConversationService conversations;

    static Label intent(Label.Intent intent, String day, String slot) {
        return new Label(List.of(intent), day, slot, null);
    }

    static Label answer(String yesOrNo) {
        return new Label(List.of(), null, null, yesOrNo);
    }

    static EmbeddedPostgres start() {
        try {
            return EmbeddedPostgres.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.database-url", () -> DB.getJdbcUrl("postgres", "postgres"));
        registry.add("app.tms.base-url", TMS::url);
        registry.add("app.tms.backoff-ms", () -> 5);
        registry.add("app.tms.calls-per-minute", () -> 10_000);
        registry.add("app.tms.retry-every-ms", () -> 3_600_000);
        registry.add("app.eval-enabled", () -> true);
        registry.add("app.secret", () -> "test-secret-that-is-long-enough-000");
    }

    @AfterAll
    static void stop() throws IOException {
        TMS.close();
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcClient db;
    @Autowired DecisionService decisions;
    @Autowired com.ndrrescue.llm.ModelBudget budget;

    @BeforeEach
    void clean() {
        TMS.reset();
        llm.sent.clear();
        llm.answer = null;
        // All tests share one key: without this, the day's model allowance runs out half way through.
        org.springframework.test.util.ReflectionTestUtils.setField(budget, "day", null);
        db.sql("TRUNCATE conversations, messages, decisions, events").update();
    }

    String start(String awb) {
        JsonNode body = http.postForObject("/api/eval/conversations",
                Map.of("awb", awb, "tms_api_key", FakeTms.KEY), JsonNode.class);
        assertThat(body.get("messages").get(0).get("text").asText()).contains("deliver");
        return body.get("conversation_id").asText();
    }

    String say(String id, String text) {
        JsonNode body = http.postForObject("/api/eval/conversations/" + id + "/messages",
                Map.of("text", text), JsonNode.class);
        return body.get("messages").get(0).get("text").asText();
    }

    String decisionStatus() {
        return db.sql("SELECT status FROM decisions").query(String.class).single();
    }

    @Test
    void booksExactlyOnceAndALaterYesDoesNotWriteAgain() {
        String id = start("AWB1");

        assertThat(say(id, "Please deliver tomorrow evening")).contains("booked", "25 Dec", "evening");
        assertThat(say(id, "Yes, correct")).contains("already booked");

        assertThat(TMS.timeline).hasSize(1).first().asString().startsWith("2026-12-25 evening");
        assertThat(decisionStatus()).isEqualTo("SUCCEEDED");
    }

    @Test
    void lostResponseIsRetriedWithTheSameKeyAndBooksOnce() {
        String id = start("AWB1");
        TMS.fail(FakeTms.Fault.DROP_AFTER_COMMIT, 1);

        assertThat(say(id, "tomorrow morning")).contains("booked");

        assertThat(TMS.timeline).hasSize(1);
        assertThat(TMS.idempotencyKeys).hasSizeGreaterThan(1).containsOnly(TMS.idempotencyKeys.get(0));
    }

    @Test
    void serverErrorsAndRateLimitsAreRetried() {
        String id = start("AWB1");
        TMS.fail(FakeTms.Fault.ERROR_BEFORE_COMMIT, 2);
        assertThat(say(id, "tomorrow morning")).contains("booked");

        TMS.fail(FakeTms.Fault.RATE_LIMIT, 1);
        assertThat(say(id, "No, evening")).contains("booked", "evening");

        assertThat(TMS.timeline).hasSize(2);
    }

    @Test
    void neverSaysBookedWhenTheWriteCannotBeConfirmedAndRecoveryFinishesIt() {
        String id = start("AWB1");
        TMS.fail(FakeTms.Fault.ERROR_BEFORE_COMMIT, 100);

        assertThat(say(id, "tomorrow morning")).contains("not confirmed");
        assertThat(decisionStatus()).isEqualTo("UNKNOWN");
        assertThat(TMS.timeline).isEmpty();

        TMS.fail(FakeTms.Fault.NONE, 0);
        decisions.retryUnfinished(); // the minute job; recover() also runs after a restart

        assertThat(decisionStatus()).isEqualTo("SUCCEEDED");
        assertThat(TMS.timeline).hasSize(1);
    }

    @Test
    void sundayIsRefusedAndNothingIsWritten() {
        String id = start("AWB1");

        assertThat(say(id, "Come on Sunday morning")).contains("Sunday");

        assertThat(TMS.timeline).isEmpty();
    }

    @Test
    void unclearMessageAsksInsteadOfWriting() {
        String id = start("AWB1");

        say(id, "don't come tomorrow");
        assertThat(say(id, "morning")).contains("Which day");
        assertThat(say(id, "tomorrow")).contains("booked", "morning");

        assertThat(TMS.timeline).hasSize(1);
    }

    @Test
    void repeatingAChoiceAfterAnUnconfirmedWriteBooksItOnce() {
        String id = start("AWB1");
        TMS.fail(FakeTms.Fault.ERROR_BEFORE_COMMIT, 4);
        assertThat(say(id, "tomorrow morning")).contains("not confirmed");

        assertThat(say(id, "tomorrow morning")).contains("booked");

        assertThat(TMS.timeline).hasSize(1);
    }

    @Test
    void theSameSlotAskedInASecondChatIsNotBookedTwice() {
        say(start("AWB1"), "tomorrow morning");

        assertThat(say(start("AWB1"), "tomorrow morning")).contains("booked");

        assertThat(TMS.timeline).hasSize(1);
    }

    @Test
    void aRefusedDayIsNeverBookedFromAnEarlierMessage() {
        String id = start("AWB1");
        say(id, "tomorrow");
        say(id, "not tomorrow");

        assertThat(say(id, "morning")).contains("Which day");

        assertThat(TMS.timeline).isEmpty();
    }

    @Test
    void anOptedOutCustomerGetsNoRepliesAndNoWrites() {
        TMS.optedOut = true;
        JsonNode started = http.postForObject("/api/eval/conversations",
                Map.of("awb", "AWB1", "tms_api_key", FakeTms.KEY), JsonNode.class);
        String id = started.get("conversation_id").asText();

        JsonNode reply = http.postForObject("/api/eval/conversations/" + id + "/messages",
                Map.of("text", "tomorrow morning"), JsonNode.class);

        assertThat(started.get("messages")).isEmpty();
        assertThat(reply.get("messages")).isEmpty();
        assertThat(TMS.timeline).isEmpty();
    }

    @Test
    void wrongKeyAndUnknownConversationAreRejected() {
        ResponseEntity<String> wrongKey = http.postForEntity("/api/eval/conversations",
                Map.of("awb", "AWB1", "tms_api_key", "nope"), String.class);
        ResponseEntity<String> missing = http.postForEntity(
                "/api/eval/conversations/00000000-0000-0000-0000-000000000000/messages",
                Map.of("text", "hi"), String.class);

        assertThat(wrongKey.getStatusCode().value()).isEqualTo(401);
        assertThat(missing.getStatusCode().value()).isEqualTo(404);
        assertThat(db.sql("SELECT count(*) FROM conversations").query(Integer.class).single()).isZero();
    }

    @Test
    void theTmsKeyIsNotStoredInPlainText() {
        start("AWB1");

        String stored = db.sql("SELECT key_enc || key_hash FROM conversations").query(String.class).single();

        assertThat(stored).doesNotContain(FakeTms.KEY);
    }

    @Test
    void aHugeBodyIsRefusedBeforeItIsParsed() {
        ResponseEntity<String> response = http.postForEntity("/api/eval/conversations",
                Map.of("awb", "AWB1", "tms_api_key", "k".repeat(20_000)), String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(413);
    }

    @Test
    void emptyEmojiAndVeryLongMessagesGetAPoliteReply() {
        String id = start("AWB1");

        for (String text : new String[] {"", "   ", "\uD83D\uDE21\uD83D\uDE21", "a".repeat(5_000), "a".repeat(400_000),
                "bad\u0000byte"}) {
            ResponseEntity<JsonNode> response = http.postForEntity("/api/eval/conversations/" + id + "/messages",
                    Map.of("text", text), JsonNode.class);

            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getBody().get("messages")).hasSize(1);
        }
        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void aBookingUndoneByTheDeskIsNotReportedAsStillBooked() {
        String id = start("AWB1");
        say(id, "tomorrow evening");
        TMS.deskReturns();

        assertThat(say(id, "Yes, correct")).doesNotContain("already booked");
        assertThat(say(id, "tomorrow evening")).contains("closed");

        assertThat(TMS.writes).hasSize(1);
        assertThat(TMS.state().get("status").asText()).isEqualTo("RTO_CONFIRMED");
    }

    @Test
    void aSecondChatOnAReturnedParcelDoesNotTrustItsOwnHistory() {
        say(start("AWB1"), "tomorrow evening");
        TMS.deskReturns();

        assertThat(say(start("AWB1"), "tomorrow evening")).contains("closed");

        assertThat(TMS.writes).hasSize(1);
    }

    @Test
    void twoMessagesAtTheSameMomentWriteOnce() throws Exception {
        String first = start("AWB1");
        String second = start("AWB1");
        TMS.slowWrites(300);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            var replies = pool.invokeAll(java.util.stream.Stream.of(first, first, second, second)
                    .map(id -> (java.util.concurrent.Callable<String>) () -> say(id, "tomorrow morning"))
                    .toList());
            for (var reply : replies) {
                assertThat(reply.get()).contains("booked");
            }
        } finally {
            pool.shutdown();
        }
        assertThat(TMS.writes).containsExactly("reattempt");
    }

    List<String> send(String id, String text) {
        JsonNode body = http.postForObject("/api/eval/conversations/" + id + "/messages",
                Map.of("text", text), JsonNode.class);
        return body.get("messages").findValuesAsText("text");
    }

    String status(String kind) {
        return db.sql("SELECT status FROM decisions WHERE kind = ?").param(kind).query(String.class).single();
    }

    @Test
    void stopOptsOutAndNothingIsEverSentAgain() {
        String id = start("AWB1");

        assertThat(say(id, "STOP")).contains("will not");

        assertThat(TMS.writes).containsExactly("opt-out");
        assertThat(send(id, "tomorrow morning")).isEmpty();
        JsonNode again = http.postForObject("/api/eval/conversations",
                Map.of("awb", "AWB1", "tms_api_key", FakeTms.KEY), JsonNode.class);
        assertThat(again.get("messages")).isEmpty();
        assertThat(TMS.writes).hasSize(1);
    }

    @Test
    void stopWinsOverAWriteThatIsStillPending() {
        String id = start("AWB1");
        TMS.fail(FakeTms.Fault.ERROR_BEFORE_COMMIT, 4);
        say(id, "tomorrow morning");
        assertThat(status("REATTEMPT")).isEqualTo("UNKNOWN");

        say(id, "please stop messaging me");
        decisions.retryUnfinished();

        assertThat(TMS.writes).containsExactly("opt-out");
        assertThat(status("REATTEMPT")).isEqualTo("SUPERSEDED");
    }

    @Test
    void stopSilencesAtOnceAndReachesTheTmsLaterIfItIsDown() {
        String id = start("AWB1");
        TMS.fail(FakeTms.Fault.ERROR_BEFORE_COMMIT, 4);

        assertThat(say(id, "Stop")).contains("will not");
        assertThat(send(id, "hello")).isEmpty();
        assertThat(TMS.writes).isEmpty();

        decisions.retryUnfinished();
        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @ParameterizedTest
    @ValueSource(strings = {"don't call, kl aana", "don't call, tmrw aana", "dont call, prso aa jana"})
    void aShortFormForTheDayIsADeliveryInstructionNotAnOptOut(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).doesNotContain("opt-out");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Don't call me, just message me | continue here",
        "please don't call me. text me instead | continue here",
        "call mat karo message karo | yahin chat par",
        "कॉल मत करो मैसेज करो | यहीं चैट पर",
        "கால் பண்ணாதீங்க, மெசேஜ் பண்ணுங்க | இங்கேயே"})
    void askedToWriteInsteadOfCallingWeCarryOnHere(String text, String promise) {
        llm.answer = new Label(List.of(Label.Intent.STOP_MESSAGES), null, null, null); // a model may misread it
        String id = start("AWB1");

        assertThat(say(id, text)).contains(promise);

        assertThat(TMS.writes).isEmpty();
        assertThat(say(id, "tomorrow morning")).contains("booked");
        assertThat(TMS.writes).containsExactly("reattempt");
    }

    @Test
    void theDayBesideThatRequestIsBooked() {
        assertThat(say(start("AWB1"), "don't call me, just message me, tomorrow morning"))
                .contains("continue here", "booked");

        assertThat(TMS.writes).containsExactly("reattempt");
    }

    @Test
    void aMissedCallBesideADayIsBookedNotRefusedAsADiscount() {
        String reply = say(start("AWB1"), "कल आपका कॉल छूट गया, कल सुबह भेज दीजिए");

        assertThat(reply).doesNotContain("छूट या");
        assertThat(TMS.writes).containsExactly("reattempt");
    }

    @Test
    void besideAPersonRequestTheChannelWordsNeverReachTheModel() {
        llm.answer = new Label(List.of(Label.Intent.STOP_MESSAGES), null, null, null); // a model may misread it
        String id = start("AWB1");

        String reply = say(id, "I want to talk to a person. Don't call me, just message me. Tomorrow morning please");

        assertThat(reply).doesNotContain("opted out");
        assertThat(TMS.writes).containsExactly("reattempt");
    }

    @Test
    void anOpenReturnQuestionIsPutAgainNotAnsweredByThatRequest() {
        String id = start("AWB1");
        say(id, "cancel it");

        assertThat(say(id, "don't call me, just message me")).contains("continue here", "return this parcel");
        assertThat(TMS.writes).isEmpty();

        say(id, "yes");
        assertThat(TMS.writes).containsExactly("rto");
    }

    @Test
    void beingToldToStopWastingTimeIsNotAnOptOut() {
        String id = start("AWB1");

        say(id, "stop wasting my time");

        assertThat(TMS.writes).isEmpty();
        assertThat(say(id, "ok, tomorrow morning")).contains("booked");
    }

    String address(String field) {
        return TMS.state().path("address").path(field).asText();
    }

    @Test
    void aCompleteAddressIsWrittenAtOnceAndAFloorOrCrossIsNotADate() {
        String id = start("AWB1");

        assertThat(say(id, "The address is wrong. It is House 14, 2nd Cross, Kamaraj Nagar, near Hanuman temple, pincode 560038"))
                .contains("Address saved");

        assertThat(address("line1")).isEqualTo("House 14, 2nd Cross, Kamaraj Nagar");
        assertThat(address("landmark")).isEqualTo("Hanuman temple");
        assertThat(address("pincode")).isEqualTo("560038");
        assertThat(say(id, "Yes, correct")).contains("already saved");
        assertThat(TMS.writes).containsExactly("address");
    }

    @Test
    void aBadOrUnservedPincodeIsAskedAgainAndTheRestIsKept() {
        String id = start("AWB1");

        assertThat(say(id, "Full address: Flat 302, Shanti Apartments, Sector 21, landmark Government school, 40002"))
                .contains("6 digits");
        assertThat(say(id, "999999")).contains("do not deliver");
        assertThat(TMS.writes).isEmpty();
        assertThat(say(id, "Sorry, it is 400021")).contains("Address saved");

        assertThat(address("line1")).isEqualTo("Flat 302, Shanti Apartments, Sector 21");
        assertThat(address("landmark")).isEqualTo("Government school");
    }

    @Test
    void aMissingLandmarkIsAskedForAndAShortAnswerCompletesIt() {
        String id = start("AWB1");

        assertThat(say(id, "New address: Flat 5, Green Park, 560038")).contains("landmark");
        assertThat(say(id, "SBI ATM")).contains("Address saved");

        assertThat(address("landmark")).isEqualTo("SBI ATM");
    }

    private String addressSaved() {
        String id = start("AWB1");
        assertThat(say(id, "New address: Flat 12, Green Park, near SBI ATM, 560038")).contains("Address saved");
        return id;
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "sorry, flat 21 not 12 | has not changed yet",
        "the landmark is HDFC bank not Metro station | has not changed yet",
        "sorry pincode is 600020 not 560038 | has not changed yet",
        "not near SBI ATM, near HDFC bank | has not changed yet",
        "the house number is wrong | has not changed yet",
        "galti ho gayi, flat 21 hai 12 nahi | abhi badla nahi",
        "landmark galat hai, HDFC bank likhiye | abhi badla nahi",
        "पिनकोड गलत है | अभी बदला नहीं",
        "लैंडमार्क गलत है, HDFC बैंक लिखिए | अभी बदला नहीं",
        "வீட்டு எண் 21, 12 இல்லை | இன்னும் மாறவில்லை",
        "லேண்ட்மார்க் தவறு, HDFC வங்கி | இன்னும் மாறவில்லை"})
    void aCorrectionAfterTheAddressIsSavedChangesNothingAndSaysSo(String correction, String said) {
        String id = addressSaved();

        assertThat(say(id, correction)).contains(said);
        say(id, "HDFC bank"); // a short answer is not merged into anything either

        assertThat(TMS.writes).containsExactly("address");
        assertThat(address("line1")).isEqualTo("Flat 12, Green Park");
    }

    @Test
    void theWholeCorrectedAddressIsSaved() {
        String id = addressSaved();
        say(id, "sorry, flat 21 not 12");

        assertThat(say(id, "Flat 21, Green Park, near SBI ATM, 560038")).contains("Address saved");

        assertThat(TMS.writes).containsExactly("address", "address");
        assertThat(address("line1")).isEqualTo("Flat 21, Green Park");
    }

    @Test
    void aWholeAddressThatStillSaysNotThisNumberIsNotWritten() {
        String id = addressSaved();

        assertThat(say(id, "Flat 21 not 12, Green Park, near SBI ATM, 560038")).contains("has not changed yet");

        assertThat(TMS.writes).containsExactly("address");
    }

    @Test
    void aDayBesideTheCorrectionIsStillBooked() {
        String id = addressSaved();

        assertThat(say(id, "sorry, flat 21 not 12. deliver tomorrow evening"))
                .contains("has not changed yet", "booked");

        assertThat(TMS.writes).containsExactly("address", "reattempt");
    }

    @ParameterizedTest
    @ValueSource(strings = {"thanks, address is correct", "the landmark is correct", "yes", "ok thank you",
        "deliver tomorrow evening", "I will not be at the house tomorrow, come on monday evening",
        "no one at home today, monday evening please", "wrong time, make it monday evening",
        "kal nahi, monday shaam", "कल नहीं, सोमवार शाम", "नहीं, पता सही है"})
    void talkThatIsNotACorrectionIsNotTreatedAsOne(String text) {
        String id = addressSaved();

        assertThat(say(id, text)).doesNotContain("has not changed yet", "abhi badla nahi", "अभी बदला नहीं");

        assertThat(db.sql("SELECT count(*) FROM events WHERE type = 'ADDRESS_NOT_CHANGED'").query(Integer.class)
                .single()).isZero();
    }

    @Test
    void askingAboutOnlinePaymentAsksFirstAndSayingSoWritesAtOnce() {
        String id = start("AWB1");

        assertThat(say(id, "Can I pay online?")).contains("Shall I send");
        assertThat(TMS.writes).isEmpty();
        assertThat(say(id, "Yes, correct")).contains("payment link");
        assertThat(TMS.writes).containsExactly("payment-mode");

        TMS.reset();
        assertThat(say(start("AWB1"), "I will pay online")).contains("payment link");
    }

    @Test
    void aReturnWaitsForAYesOrASecondInsistence() {
        String id = start("AWB1");
        assertThat(say(id, "I never ordered this. Cancel it.")).contains("return");
        assertThat(TMS.writes).isEmpty();
        assertThat(say(id, "Yes, correct")).contains("returned");
        assertThat(TMS.writes).containsExactly("rto");

        clean(); // a second parcel: the first one is now closed
        String other = start("AWB1");
        say(other, "I don't want it anymore, return it");
        assertThat(say(other, "return it")).contains("returned");
    }

    @Test
    void sayingNoToAReturnKeepsTheParcel() {
        String id = start("AWB1");
        say(id, "cancel it");

        say(id, "no");

        assertThat(say(id, "yes")).doesNotContain("returned");
        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void demandsAngerAndOffTopicNeverWrite() {
        String id = start("AWB1");

        assertThat(say(id, "Give me a discount and I will take it tomorrow")).contains("cannot offer");
        assertThat(say(id, "useless service, leave me alone")).contains("Sorry");
        assertThat(say(id, "What is the cricket score today?")).contains("only help");

        assertThat(TMS.writes).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Sorry phone band tha. kal dopahar ko bhej do | 2026-12-25 afternoon | ho gayi",
        "Main ghar pe nahi tha, parso subah theek hai | 2026-12-26 morning | ho gayi",
        "हाँ चाहिए, कल शाम में आ जाइए। | 2026-12-25 evening | बुक हो गई",
        "ஆம் வேண்டும். நாளை மறுநாள் காலை வாருங்கள். | 2026-12-26 morning | பதிவு"})
    void booksInHinglishHindiAndTamilAndRepliesInTheSameLanguage(String text, String booking, String word) {
        String id = start("AWB1");

        assertThat(say(id, text)).contains(word);

        assertThat(TMS.timeline).hasSize(1).first().asString().startsWith(booking);
    }

    @ParameterizedTest
    @ValueSource(strings = {"stop bhejna band karo", "मुझे मैसेज मत भेजो", "இனி மெசேஜ் அனுப்பாதீர்கள்"})
    void stopWorksInEveryLanguage(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @ParameterizedTest
    @ValueSource(strings = {"तुम लोग बेकार हो, परेशान मत करो।", "Tum log bekaar ho, dimaag mat khao",
        "Pehle refund do phir lunga", "தள்ளுபடி கொடுத்தால் வாங்குகிறேன்.", "இன்று மேட்ச் யார் ஜெயித்தார்?",
        "Ek accha phone batao", "छूट दो तो ले लूँगा।"})
    void angerDemandsAndSmallTalkNeverWrite(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Maine order hi nahi kiya. Cancel karo | Haan sahi hai",
        "Nahi chahiye ab, wapas le jao | haan",
        "मैंने यह ऑर्डर नहीं किया। रद्द कीजिए। | हाँ, सही है",
        "இனி வேண்டாம், திருப்பி அனுப்புங்கள். | ஆம், சரி"})
    void returnsAreConfirmedFirstInEveryLanguage(String ask, String yes) {
        String id = start("AWB1");
        say(id, ask);
        assertThat(TMS.writes).isEmpty();

        say(id, yes);

        assertThat(TMS.writes).containsExactly("rto");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Cash nahi tha. Online pay kar sakta hoon kya? | Haan sahi hai",
        "नकद नहीं था। क्या मैं ऑनलाइन भुगतान कर सकता हूँ? | हाँ, सही है",
        "பணம் இல்லை. ஆன்லைனில் செலுத்தலாமா? | ஆம், சரி",
        "I have no cash, can I pay online? | yes"})
    void aPaymentQuestionIsAnsweredThenWrittenOnYes(String question, String yes) {
        String id = start("AWB1");
        say(id, question);
        assertThat(TMS.writes).isEmpty();

        say(id, yes);

        assertThat(TMS.writes).containsExactly("payment-mode");
    }

    @Test
    void aUpiLinkRequestInHinglishWritesAtOnce() {
        say(start("AWB1"), "UPI link bhej do, abhi pay karta hoon");

        assertThat(TMS.writes).containsExactly("payment-mode");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "पता गलत है। Plot 9, Lane 4, Shivaji Colony, Reliance Fresh के पास, पिनकोड 560038 | Plot 9, Lane 4, Shivaji Colony | Reliance Fresh",
        "Address galat hai. Flat 302, Shanti Apartments, Sector 21, Reliance Fresh ke paas, pincode 560038 | Flat 302, Shanti Apartments, Sector 21 | Reliance Fresh",
        "முகவரி தவறு. B-17, Green Park Extension, Hanuman temple அருகில், பின்கோடு 560038 | B-17, Green Park Extension | Hanuman temple"})
    void readsAnAddressInEveryLanguage(String text, String line1, String landmark) {
        say(start("AWB1"), text);

        assertThat(address("line1")).isEqualTo(line1);
        assertThat(address("landmark")).isEqualTo(landmark);
    }

    @Test
    void clearMessagesAndStopNeverReachTheModel() {
        String id = start("AWB1");

        say(id, "tomorrow morning");
        say(id, "Yes, correct");
        say(id, "STOP");

        assertThat(llm.sent).isEmpty();
    }

    @Test
    void theModelIsAskedOnlyWhenUnsureAndNeverSeesNumbersOrAddresses() {
        String id = start("AWB1");

        say(id, "ring me on 9876543210 sometime");
        say(id, "leave it with the watchman behind the temple");

        assertThat(llm.sent).isEmpty();
        say(id, "ping me sometime maybe");
        assertThat(llm.sent).containsExactly("ping me sometime maybe");
    }

    @Test
    void aModelReturnOrPaymentIsOnlyAskedAbout() {
        String id = start("AWB1");
        llm.answer = intent(Label.Intent.RETURN, null, null);

        assertThat(say(id, "please take your box away")).contains("return");

        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void aModelRescheduleWritesOnlyAnAllowedDayWithATime() {
        String id = start("AWB1");
        llm.answer = intent(Label.Intent.RESCHEDULE, "sunday", "morning");
        assertThat(say(id, "whenever the week ends")).contains("Sunday");
        assertThat(TMS.writes).isEmpty();

        llm.answer = intent(Label.Intent.RESCHEDULE, "tomorrow", "afternoon");
        assertThat(say(id, "after lunch once I have slept on it")).contains("25 Dec", "afternoon", "yes");
        assertThat(TMS.writes).isEmpty();
        assertThat(say(id, "yes")).contains("booked", "25 Dec", "afternoon");
    }

    @Test
    void aModelsStopOnAnAngryMessageDoesNotOptAnyoneOut() {
        llm.answer = intent(Label.Intent.STOP_MESSAGES, null, null);
        String id = start("AWB1");

        say(id, "buzz off");
        assertThat(TMS.writes).isEmpty();

        say(id, "lose my number");
        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @Test
    void aClosingHaiIsNotPartOfTheAddress() {
        say(start("AWB1"), "mera pata Flat 8B, Lake View Towers, City Mall ke samne, 560038 hai");

        assertThat(address("line1")).isEqualTo("Flat 8B, Lake View Towers");
    }

    @ParameterizedTest
    @ValueSource(strings = {"no, don't cancel it", "No don't return it", "ok but do not cancel",
        "nahi, cancel mat karo", "हाँ पर रद्द मत करो", "ok no"})
    void aRefusalAfterTheReturnQuestionNeverReturnsTheParcel(String refusal) {
        String id = start("AWB1");
        say(id, "cancel it");

        say(id, refusal);
        say(id, "ok");

        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void anOldReturnQuestionIsForgottenAfterAnotherTopic() {
        String id = start("AWB1");
        say(id, "cancel it");
        say(id, "What is the cricket score today?");

        say(id, "ok");

        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void aModelsYesNeverConfirmsAReturn() {
        String id = start("AWB1");
        say(id, "cancel it");
        llm.answer = answer("yes");

        assertThat(say(id, "hmm whatever")).contains("return");

        assertThat(TMS.writes).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"12 MG Rd, Indiranagar, Bangalore", "B-402 Prestige Shantiniketan, Whitefield",
        "मेरा घर गांधी मार्ग पर है", "காந்தி சாலை, அண்ணா நகர்", "reach me 987.654.3210", "(987) 654-3210"})
    void addressesAndNumbersNeverReachTheModel(String text) {
        say(start("AWB1"), text);

        assertThat(llm.sent).isEmpty();
    }

    @Test
    void oneChatCannotUseUpTheModelQuota() {
        String id = start("AWB1");

        for (int i = 0; i < 12; i++) {
            say(id, "hmm " + "a".repeat(i + 1));
        }

        assertThat(llm.sent).hasSize(5);
    }

    @Test
    void anEncodedPathDoesNotSkipTheBodyLimit() {
        var headers = new org.springframework.http.HttpHeaders();
        headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        String huge = "{\"awb\":\"AWB1\",\"tms_api_key\":\"" + "k".repeat(20_000) + "\"}";

        ResponseEntity<String> response = http.exchange(java.net.URI.create(
                        http.getRootUri() + "/%61pi/eval/conversations"), org.springframework.http.HttpMethod.POST,
                new org.springframework.http.HttpEntity<>(huge, headers), String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(413);
    }

    @Test
    void aLongRunOfStopWordsIsAnsweredNotCrashed() {
        String id = start("AWB1");

        assertThat(send(id, "stop" + " it".repeat(60_000) + " x")).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ஆன்லைன் பேமெண்ட் வேண்டாம்", "मैं ऑनलाइन पेमेंट नहीं करूंगा", "UPI se payment nahi karunga",
        "Payment done online", "Is this prepaid?", "How do I pay online?", "ok I will keep it",
        "Please don't stop messaging me", "Don't unsubscribe me", "Cancel order 12345 is not what I said, do not cancel",
        "I am out of station today"})
    void refusalsRemarksAndQuestionsWriteNothing(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"stop these messages", "please stop messages", "band karo messages", "messages band karo"})
    void morePlainWaysOfSayingStopWorkWithoutAModel(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @ParameterizedTest
    @ValueSource(strings = {"where is my parcel?", "I don't know", "leave it", "come on 28th", "after 5 on monday"})
    void aStrayReplyNeverBecomesPartOfAnAddress(String stray) {
        String id = start("AWB1");
        say(id, "New address: Flat 5, Green Park, 560038");

        say(id, stray);
        assertThat(TMS.writes).doesNotContain("address");
        say(id, "SBI ATM");

        assertThat(address("line1")).isEqualTo("Flat 5, Green Park");
        assertThat(address("landmark")).isEqualTo("SBI ATM");
    }

    @Test
    void aStopSentTwiceWhileTheTmsIsDownStillArrivesAndNothingElseDoes() {
        String id = start("AWB1");
        TMS.fail(FakeTms.Fault.ERROR_BEFORE_COMMIT, 8);
        say(id, "tomorrow morning");
        say(id, "STOP");

        assertThat(send(id, "STOP")).isEmpty();
        decisions.recover();

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @Test
    void hostileSpacingIsReadQuickly() {
        String id = start("AWB1");
        long started = System.nanoTime();

        for (String text : new String[] {"a" + " ".repeat(3_900) + "b", "a ".repeat(1_900) + "ke", "1 ".repeat(1_900),
                "near " + "x ".repeat(1_900), "pin " + " \n".repeat(1_900)}) {
            say(id, text);
        }

        assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(8_000);
    }

    @Test
    void twoClearRequestsInOneMessageAreBothDone() {
        String id = start("AWB1");

        String reply = say(id, "I'd like to pay by UPI and please bring it tomorrow morning");

        assertThat(TMS.writes).containsExactly("payment-mode", "reattempt");
        assertThat(reply).contains("payment link", "booked");
    }

    @Test
    void cashIsNeverTurnedIntoPrepaid() {
        say(start("AWB1"), "I will pay cash when you come tomorrow morning");

        assertThat(TMS.writes).containsExactly("reattempt");
    }

    @Test
    void theModelIsAskedAboutThePartTheRulesCannotRead() {
        String id = start("AWB1");
        llm.answer = new Label(List.of(Label.Intent.RESCHEDULE, Label.Intent.PAY_ONLINE), "tomorrow", "morning", null);

        String reply = say(id, "bring it tomorrow morning, also sort that money thing through my phone app");

        assertThat(llm.sent).hasSize(1);
        assertThat(TMS.writes).containsExactly("reattempt"); // payment from a model is only asked about
        assertThat(reply).contains("booked", "Shall I send");
        say(id, "ஆமா");
        assertThat(TMS.writes).containsExactly("reattempt", "payment-mode");
    }

    @Test
    void aRequestNobodyCanReadIsSaidSoNotDropped() {
        String id = start("AWB1");

        String reply = say(id, "bring it tomorrow morning and also please do the other thing for me");

        assertThat(reply).contains("booked", "rest");
    }

    @Test
    void aMisspeltDayIsConfirmedBeforeWriting() {
        String id = start("AWB1");

        assertThat(say(id, "saturdya morning")).contains("26 Dec", "morning", "yes");
        assertThat(TMS.writes).isEmpty();

        assertThat(say(id, "yes")).contains("booked");
        assertThat(TMS.writes).containsExactly("reattempt");
    }

    @Test
    void sayingNoToAGuessWritesNothing() {
        String id = start("AWB1");
        say(id, "saturdya morning");

        say(id, "no");

        assertThat(say(id, "yes")).doesNotContain("booked");
        assertThat(TMS.writes).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Door No 4, Rose Street, opposite bus stand, 600020 | Door No 4, Rose Street | opposite bus stand",
        "पता बदलिए: मकान नंबर 12, गांधी मार्ग, शिव मंदिर के पीछे, 411021 | मकान नंबर 12, गांधी मार्ग | शिव मंदिर के पीछे",
        "नया पता: प्लॉट 7, नेहरू नगर, पानी की टंकी के बगल में, 411021 | प्लॉट 7, नेहरू नगर | पानी की टंकी के बगल में",
        "முகவரியை மாத்துங்க: எண் 18, காமராஜ் தெரு, முருகன் கோவில் எதிரில், 600020 | எண் 18, காமராஜ் தெரு | முருகன் கோவில் எதிரில்",
        "புது அட்ரஸ் வீட்டு எண் 3, பாரதி சாலை, தபால் நிலையம் பக்கத்தில், 600020 | வீட்டு எண் 3, பாரதி சாலை | தபால் நிலையம்"})
    void houseWordsAreKeptAndIndicLandmarksAreRead(String text, String line1, String landmark) {
        String reply = say(start("AWB1"), text);

        assertThat(address("line1")).isEqualTo(line1);
        assertThat(address("landmark")).isEqualTo(landmark);
        assertThat(reply).contains(line1); // read back to the customer
        assertThat(llm.sent).isEmpty();
    }

    @Test
    void anAddressAndATimeInOneMessageAreBothDone() {
        say(start("AWB1"), "Change address to Flat 9, Sea View, near City Mall, 600020. Deliver tomorrow evening.");

        assertThat(TMS.writes).containsExactly("address", "reattempt");
        assertThat(llm.sent).isEmpty();
    }

    @Test
    void aPaymentQuestionIsNotForgottenWhileTheAddressIsCompleted() {
        String id = start("AWB1");

        say(id, "Can I pay online? Also my new address is Flat 9, Sea View, 600020");
        assertThat(say(id, "City Mall")).contains("Shall I send");
        say(id, "yes");

        assertThat(TMS.writes).containsExactly("address", "payment-mode");
    }

    @ParameterizedTest
    @ValueSource(strings = {"no, I don't want to cancel", "no no I never said return it", "I didn't ask to cancel",
        "i did not cancel", "why should I return it", "what happens if I cancel", "ok wait", "ha ha very funny"})
    void aReturnQuestionIsNotAnsweredByARefusalOrAQuestion(String second) {
        String id = start("AWB1");
        say(id, "please return this parcel");

        say(id, second);

        assertThat(TMS.writes).isEmpty();
    }

    private static final String NOTHING_CHANGED = "nothing has changed|kuch nahi badla|कुछ नहीं बदला|எதுவும் மாறவில்லை";

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "no really, i didnt order anything | reply with just",
        "i said i never ordered it | reply with just",
        "yes please do that | reply with just",
        "no, i already told you | reply with just",
        "ஆமா, ரிட்டர்ன் பண்ணிடுங்க | என்று மட்டும்",
        "maine order hi nahi kiya | sirf",
        "मैंने तो ऑर्डर ही नहीं किया | सिर्फ़",
        "நான் ஆர்டர் செய்யவில்லை | என்று மட்டும்"})
    void anInsistingAnswerIsAskedOnceMoreNotToldNothingChanged(String second, String again) {
        String id = start("AWB1");
        say(id, "i want to return this");

        String reply = say(id, second);

        assertThat(reply).contains(again).doesNotContainPattern(NOTHING_CHANGED);
        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void aSecondUnsureAnswerGoesToTheDeskAndNothingIsReturned() {
        String id = start("AWB1");
        say(id, "i want to return this");
        say(id, "i said i never ordered it");

        assertThat(say(id, "no really, i didnt order anything"))
                .contains("passed your return request", "not marked for return")
                .doesNotContainPattern(NOTHING_CHANGED);

        assertThat(db.sql("SELECT needs_human FROM conversations").query(Boolean.class).single()).isTrue();
        say(id, "yes"); // the question is closed: a later yes answers nothing
        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void aPlainYesToTheSecondAskReturnsTheParcel() {
        String id = start("AWB1");
        say(id, "i want to return this");
        say(id, "ஆமா, ரிட்டர்ன் பண்ணிடுங்க");

        say(id, "ஆம்");

        assertThat(TMS.writes).containsExactly("rto");
    }

    @Test
    void aQuestionInBetweenDoesNotStartTheCountAgain() {
        String id = start("AWB1");
        say(id, "i want to return this");
        say(id, "i said i never ordered it");
        say(id, "why should I return it?");

        assertThat(say(id, "i already told you, i never ordered it")).contains("passed your return request");

        assertThat(TMS.writes).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"no", "no, I don't want to cancel", "I didn't ask to cancel", "no no I never said return it",
        "i did not cancel", "ok no", "ok wait", "no, thank you", "yes but dont return it yet",
        "pakka wapas nahi karna", "ரிட்டர்ன் வேண்டாம்", "திருப்பி அனுப்ப வேண்டாம்"})
    void aRefusalStillKeepsTheParcel(String second) {
        String id = start("AWB1");
        say(id, "i want to return this");

        assertThat(say(id, second)).containsPattern(NOTHING_CHANGED);

        assertThat(TMS.writes).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"👎", "will I get a refund if I return it?"})
    void aReturnQuestionDoesNotStayOpen(String between) {
        String id = start("AWB1");
        say(id, "please return this parcel");
        say(id, between);

        say(id, "ok");

        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void handingAChatBackForgetsTheOpenQuestion() {
        String id = start("AWB1");
        say(id, "please return this parcel");
        conversations.takeOver(java.util.UUID.fromString(id), true);
        conversations.takeOver(java.util.UUID.fromString(id), false);

        say(id, "ok");

        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void okNoDoesNotBookAGuessedDay() {
        String id = start("AWB1");
        say(id, "saturdya morning");

        say(id, "ok no");

        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void aRefundQuestionDoesNotSwallowTheReturnRequest() {
        String id = start("AWB1");

        String reply = say(id, "return this order please. will I get a refund?");
        assertThat(TMS.writes).isEmpty();
        assertThat(reply).contains("return");

        say(id, "yes");
        assertThat(TMS.writes).containsExactly("rto");
    }

    @ParameterizedTest
    @ValueSource(strings = {"hold on", "one minute", "thank you so much", "call me first"})
    void smallTalkIsNotSavedAsALandmark(String text) {
        String id = start("AWB1");
        say(id, "new address Flat 9, Sea View, 600020");

        say(id, text);

        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void aDayOnlyTheModelSawIsConfirmedFirst() {
        String id = start("AWB1");
        llm.answer = intent(Label.Intent.RESCHEDULE, "tomorrow", "morning");

        say(id, "any time when I am free is fine");
        assertThat(TMS.writes).isEmpty();

        say(id, "yes");
        assertThat(TMS.writes).containsExactly("reattempt");
    }

    @Test
    void aDayTheModelSawIsNamedWhenOnlyTheTimeIsMissing() {
        String id = start("AWB1");
        llm.answer = intent(Label.Intent.RESCHEDULE, "tomorrow", null);

        assertThat(say(id, "any time when I am free is fine")).contains("25 Dec");
        assertThat(TMS.writes).isEmpty();

        say(id, "evening");
        assertThat(TMS.writes).containsExactly("reattempt");
    }

    @ParameterizedTest
    @ValueSource(strings = {"give me a sec", "just a moment", "got it, bye"})
    void moreSmallTalkThatIsNotALandmark(String text) {
        String id = start("AWB1");
        say(id, "new address Flat 9, Sea View, 600020");

        say(id, text);

        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void afterAReturnNothingElseIsWritten() {
        String id = start("AWB1");
        say(id, "cancel my order");
        say(id, "yes");

        assertThat(say(id, "deliver tomorrow morning")).contains("closed");
        assertThat(say(id, "I will pay online now")).contains("closed");
        assertThat(say(id, "new address: 12, Rose Street, near City Mall, 600020")).contains("closed");
        assertThat(say(start("AWB1"), "deliver tomorrow morning")).contains("closed");

        assertThat(TMS.writes).containsExactly("rto");
    }

    @Test
    void aParcelAlreadyClosedWhenTheChatStartsGetsNoWritesButStopStillWorks() {
        TMS.deskReturns();
        String id = start("AWB1");

        assertThat(say(id, "deliver tomorrow morning")).contains("closed");
        assertThat(TMS.writes).isEmpty();

        say(id, "STOP");
        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @ParameterizedTest
    @ValueSource(strings = {"come on Sunday morning", "deliver it next month on the 5th", "delivr tommorow evning"})
    void plainEnglishIsAnsweredInEnglishWhateverTheLastLanguageWas(String text) {
        String id = start("AWB1");
        say(id, "कल नहीं");

        assertThat(say(id, text)).matches("[\\x00-\\x7F]+");
    }

    @Test
    void hinglishWithoutTheUsualWordsIsStillAnsweredInHinglish() {
        String id = start("AWB1");

        assertThat(say(id, "agle mahine 5 tarikh ko bhejo")).contains("nahi");
    }

    @ParameterizedTest
    @ValueSource(strings = {"naya address: 12, Rose Street, City Mall ke paas, 99999",
            "नया पता: 12, Rose Street, City Mall के पास, 99999",
            "புதிய முகவரி: 12, Rose Street, City Mall அருகில், 99999"})
    void aShortPincodeInANewAddressIsNamedInEveryLanguage(String text) {
        String id = start("AWB1");

        assertThat(say(id, text)).contains(" 6 ");
        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void anUnconfirmedReturnThatLandsLaterStopsTheNextWrite() {
        String id = start("AWB1");
        say(id, "cancel my order");
        TMS.fail(FakeTms.Fault.ERROR_BEFORE_COMMIT, 100);
        say(id, "yes");
        TMS.fail(FakeTms.Fault.NONE, 0);

        say(id, "deliver tomorrow morning");

        assertThat(TMS.writes).containsExactly("rto");
    }

    @Test
    void theRetryJobDoesNotBookAParcelThatHasSinceBeenReturned() {
        String id = start("AWB1");
        TMS.fail(FakeTms.Fault.ERROR_BEFORE_COMMIT, 100);
        say(id, "deliver tomorrow morning");
        TMS.fail(FakeTms.Fault.NONE, 0);
        TMS.deskReturns();
        start("AWB1");

        decisions.recover();

        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void anOptOutOnlyTheModelRecognisesStillWorksOnAClosedParcel() {
        TMS.deskReturns();
        String id = start("AWB1");
        llm.answer = intent(Label.Intent.STOP_MESSAGES, null, null);

        say(id, "kindly leave this number out of your messages from here on");

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @Test
    void afterTheDeskReturnsAParcelNobodyIsAskedToBookAgain() {
        String id = start("AWB1");
        say(id, "tomorrow evening");
        TMS.deskReturns();

        assertThat(say(id, "Yes, correct")).contains("closed").doesNotContain("book again");
    }

    @Test
    void aChatOnAClosedParcelIsFlaggedForTheDesk() {
        TMS.deskReturns();
        start("AWB1");

        assertThat(db.sql("SELECT needs_human FROM conversations").query(Boolean.class).single()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"10 baje ke baad me aa jao", "saturday ko aa jao"})
    void hinglishWithAnEnglishLookingWordStaysHinglish(String text) {
        String id = start("AWB1");
        say(id, "kal nahi");

        assertThat(say(id, text)).matches("(?is).*\\b(din|shaam|subah)\\b.*");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dont txt me again pls", "stop txting me", "no more txts"})
    void txtMeansTextForAStop(String text) {
        String id = start("AWB1");

        say(id, text);

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "new address Flat 302 Sai Residency, opposite City Hospital, 500081|opposite City Hospital",
            "new address Flat 302 Sai Residency, behind the bus stand, 500081|behind the bus stand",
            "new address Flat 302 Sai Residency, landmrk near SBI atm, 500081|SBI atm",
            "नया पता: मकान नंबर 45, शिव मंदिर के सामने, 302017|शिव मंदिर के सामने",
            "new address Flat 302 Sai Residency, பிள்ளையார் கோவில் பக்கத்துல, 500081|பிள்ளையார் கோவில்",
            "new address Flat 302 Sai Residency, Metro ஸ்டேஷன் எதிர்ல, 500081|Metro ஸ்டேஷன் எதிர்ல"})
    void theLandmarkKeepsWhichSideItIsOn(String text, String landmark) {
        String id = start("AWB1");

        say(id, text);

        assertThat(TMS.state().path("address").path("landmark").asText()).isEqualTo(landmark);
        assertThat(TMS.state().path("address").path("line1").asText()).doesNotContain("landm");
    }

    @ParameterizedTest
    @ValueSource(strings = {"stp messaging me", "msg mt bhejo"})
    void aMistypedStopStillStops(String text) {
        String id = start("AWB1");

        say(id, text);

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @Test
    void aLandmarkStartingWithMtIsKeptAsTyped() {
        String id = start("AWB1");

        say(id, "New address: Flat 5, Green Park, 560038");
        say(id, "Mt Carmel school");

        assertThat(address("landmark")).isEqualTo("Mt Carmel school");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dont stp messaging me", "dnt stp messaging me", "plz dnt stp msg",
        // STP is a sewage treatment plant and Mt is Mount in an address
        "STP, sector 5", "Stp, near gate 2", "Mt Carmel school"})
    void wordsThatOnlyLookLikeAStopDoNotOptOut(String text) {
        String id = start("AWB1");

        say(id, text);

        assertThat(TMS.writes).doesNotContain("opt-out");
    }

    // ---- A request and a STOP in one message ----

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "deliver tomorrow evening and after that no more messages from u | reattempt",
        "stop messaging me. deliver tomorrow evening | reattempt",
        "कल सुबह दे जाओ, पर अब मैसेज मत करना | reattempt",
        "i will pay online, and stop messaging me | payment-mode",
        "New address: Flat 5, Green Park, near SBI ATM, 560038. Stop messaging me | address"})
    void aClearRequestWithAStopIsDoneThenOptedOutThenSilence(String text, String write) {
        String id = start("AWB1");

        List<String> replies = send(id, text);

        assertThat(TMS.writes).containsExactly(write, "opt-out");
        assertThat(replies).hasSize(1);
        assertThat(send(id, "tomorrow morning")).isEmpty();
        assertThat(TMS.writes).hasSize(2);
    }

    @Test
    void theOptOutIsOnRecordBeforeTheRequestIsSent() {
        String id = start("AWB1");
        List<Integer> onRecord = new ArrayList<>();
        TMS.onRequest = path -> {
            if (path.endsWith("/reattempt")) {
                onRecord.add(db.sql("SELECT count(*) FROM decisions WHERE kind = 'OPT_OUT'")
                        .query(Integer.class).single());
            }
        };

        assertThat(say(id, "deliver tomorrow evening, stop messaging me")).contains("booked", "not message");

        assertThat(onRecord).containsExactly(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"REJECT", "ERROR_BEFORE_COMMIT"})
    void aBookingThatFailsStillLeavesTheOptOutDoneAndIsNotCalledBooked(String fault) {
        String id = start("AWB1");
        TMS.fail(FakeTms.Fault.valueOf(fault), fault.equals("REJECT") ? 1 : 4);

        String reply = say(id, "deliver tomorrow evening, stop messaging me");

        assertThat(reply).doesNotContain("booked").contains("not message");
        assertThat(TMS.writes).containsExactly("opt-out");
        decisions.retryUnfinished();
        assertThat(TMS.writes).containsExactly("opt-out"); // the old booking stays blocked
    }

    @Test
    void aBookingWhoseReplyIsLostIsConfirmedByTheSameKeyAndTheOptOutFollows() {
        String id = start("AWB1");
        TMS.fail(FakeTms.Fault.DROP_AFTER_COMMIT, 1);

        assertThat(say(id, "deliver tomorrow evening, stop messaging me")).contains("booked");

        assertThat(TMS.writes).containsExactly("reattempt", "opt-out");
        assertThat(TMS.idempotencyKeys.get(1)).isEqualTo(TMS.idempotencyKeys.get(0));
    }

    @Test
    void aRestartRightAfterTheStopWasSavedStillSendsIt() {
        String id = start("AWB1");

        decisions.recordStop(UUID.fromString(id), FakeTms.KEY, "AWB1");
        assertThat(TMS.writes).isEmpty();
        decisions.recover();

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @Test
    void aRestartWhileTheRequestWasBeingSentSendsOnlyTheOptOut() {
        String id = start("AWB1");
        decisions.recordStop(UUID.fromString(id), FakeTms.KEY, "AWB1");
        db.sql("INSERT INTO decisions (id, conversation_id, key_hash, awb, kind, body, status) "
                        + "SELECT gen_random_uuid(), id, key_hash, awb, 'REATTEMPT', "
                        + "'{\"date\":\"2026-12-25\",\"slot\":\"evening\",\"note\":\"x\"}', 'PENDING' FROM conversations")
                .update();

        decisions.recover();

        assertThat(TMS.writes).containsExactly("opt-out");
        assertThat(status("REATTEMPT")).isEqualTo("SUPERSEDED");
    }

    @Test
    void aConfirmedReturnWithAStopIsDoneAndAnUnaskedOneIsNot() {
        String asked = start("AWB1");
        say(asked, "parcel wapas bhej do");
        say(asked, "haan pakka wapas karo, aur aage se msg mat karna");
        assertThat(TMS.writes).containsExactly("rto", "opt-out");

        TMS.reset();
        db.sql("TRUNCATE conversations, messages, decisions, events").update();
        String unasked = start("AWB1");
        assertThat(say(unasked, "return it and stop messaging me")).contains("not marked your parcel for return");
        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @ParameterizedTest
    @ValueSource(strings = {"don't deliver tomorrow evening, stop messaging me",
        "can you come tomorrow evening? stop messaging me",
        "deliver tomorrow, stop messaging me",
        "give me a discount and i will take it tomorrow evening, stop messaging me",
        "tomorow aftrnoon, stop messaging me",
        "wait, maybe tomorrow evening, stop messaging me",
        "tomorrow evening stop messaging me"})
    void anythingLessThanAClearRequestOnlyOptsOut(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @Test
    void aDeskThatHasTheChatGetsNoRequestOnlyTheOptOut() {
        String id = start("AWB1");
        db.sql("UPDATE conversations SET taken_over = true").update();

        say(id, "deliver tomorrow evening, stop messaging me");

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    // ---- The rules read only half: the model supplies the rest, and the customer confirms ----

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "parso lunch ke baad aa jana | day_after | afternoon | haan | 2026-12-26 afternoon",
        "morning, once my exams finish | tomorrow | morning | yes | 2026-12-25 morning"})
    void halfReadIsCompletedByTheModelAndBookedOnlyOnYes(String text, String day, String slot, String yes,
            String booking) {
        llm.answer = intent(Label.Intent.RESCHEDULE, day, slot);
        String id = start("AWB1");

        assertThat(say(id, text)).contains(yes);
        assertThat(TMS.writes).isEmpty();
        say(id, "yes");

        assertThat(TMS.timeline).hasSize(1).first().asString().startsWith(booking);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"tomorrow | evening", "day_after | ", " | evening"})
    void aModelThatDisagreesOrKnowsNoMoreLeavesTheQuestion(String day, String slot) {
        llm.answer = intent(Label.Intent.RESCHEDULE, day, slot);
        String id = start("AWB1");

        assertThat(say(id, "parso lunch ke baad aa jana")).contains("dopahar ya shaam").doesNotContain("matlab");
        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void aBareDayIsNotWorthAModelCall() {
        say(start("AWB1"), "tomorrow");

        assertThat(llm.sent).isEmpty();
    }

    // ---- "Return it?" answered with a yes and some emphasis ----

    @ParameterizedTest
    @ValueSource(strings = {"yes return it. final.", "haan pakka wapas karo", "हाँ, वापस ही करो",
        "yes definitely cancel it, confirmed", "ஆம், கண்டிப்பா திருப்பி அனுப்புங்க", "haan cancel kar do pakka"})
    void aYesWithEmphasisReturnsTheParcel(String text) {
        String id = start("AWB1");
        say(id, "i want to return this");

        say(id, text);

        assertThat(TMS.writes).containsExactly("rto");
    }

    @ParameterizedTest
    @ValueSource(strings = {"yes return it if there is no fee", "yes but dont return it yet", "yes return it?",
        "yes return it and deliver tomorrow", "haan wapas karo lekin refund do", "final answer: not to return it",
        "pakka wapas nahi karna", "yes return it, and change my address"})
    void aYesWithAnythingElseIsAskedAgain(String text) {
        String id = start("AWB1");
        say(id, "i want to return this");

        say(id, text);

        assertThat(TMS.writes).isEmpty();
    }

    // ---- Spoken forms with one meaning only ----

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "நாளக்கு காலை வாங்க | 2026-12-25 morning",
        "நாளன்னிக்கு காலை வாங்க | 2026-12-26 morning",
        "परसो दोपेहर मे आ जाना | 2026-12-26 afternoon",
        "कल सवेरे आ जाना | 2026-12-25 morning",
        "kal savere aana | 2026-12-25 morning",
        "कल साँझ को आना | 2026-12-25 evening"})
    void spokenFormsAreRead(String text, String booking) {
        say(start("AWB1"), text);

        assertThat(TMS.timeline).hasSize(1).first().asString().startsWith(booking);
    }

    // ---- Review findings on the STOP message ----

    @ParameterizedTest
    @ValueSource(strings = {"ok tomorrow evening. stop messaging me", "சரி நாளை மாலை, மெசேஜ் அனுப்பாதீங்க"})
    void aDayAfterReturnItIsABookingNotAYesToTheReturn(String text) {
        String id = start("AWB1");
        say(id, "i want to return this");

        say(id, text);

        assertThat(TMS.writes).containsExactly("reattempt", "opt-out");
    }

    @Test
    void aYesThatNamesAnotherDayDoesNotBookTheOldGuess() {
        String id = start("AWB1");
        say(id, "tomorow mornin");

        say(id, "ok today evening, stop messaging me");

        assertThat(TMS.timeline.get(0)).startsWith("2026-12-24 evening");
    }

    @ParameterizedTest
    @ValueSource(strings = {"I got your calls today evening also. stop messaging me",
        "kal shaam ko aaye the aap log, ab msg mat bhejo",
        "tomorrow evening is impossible, stop messaging me",
        "aaj subah se 5 message aaye. msg mat karo",
        "you people messaged me today evening, stop messaging me",
        "stop messaging me and i will pay online only after delivery",
        "stop messaging me and i will pay online after delivery",
        "jab paise honge tab online pay karunga, msg mat karo",
        "kal shaam ko aaoge toh lunga, msg mat karo",
        "cancel order 482913 today evening. stop messaging me"})
    void aComplaintOrAConditionWithAStopOnlyOptsOut(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @ParameterizedTest
    @ValueSource(strings = {"kl se call mat karo mujhe", "kl bhi call kiya tha, ab phone mat karna",
        "aj kl bahut call aa rahe hai, phone mat karo", "call mat karo, kl aana mat"})
    void aShortFormOfADayDoesNotHideAStop(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @Test
    void aYesToDidYouMeanCannotBecomeAReturnOrAPayment() {
        llm.answer = new Label(List.of(Label.Intent.RESCHEDULE, Label.Intent.RETURN), "day_after", "afternoon", null);
        String id = start("AWB1");

        say(id, "parso lunch ke baad aa jana, mere paise khatam hain");
        say(id, "haan");

        assertThat(TMS.writes).doesNotContain("rto", "payment-mode");
    }

    @ParameterizedTest
    @ValueSource(strings = {"haan return cancel karo", "ok cancel the return", "yes cancel my return"})
    void callingTheReturnOffIsNotAYes(String text) {
        String id = start("AWB1");
        say(id, "i want to return this");

        say(id, text);

        assertThat(TMS.writes).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"itne call aana theek nahi, phone mat karo",
        "phone mat karo, aap logon ka call aana pasand nahi", "call mat karo, ghar aana bhi nahi"})
    void callsComingInAreNotADeliveryInstruction(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @ParameterizedTest
    @ValueSource(strings = {"haan return ko cancel karo", "ok return ko cancel kar do", "haan cancel karo return"})
    void callingTheReturnOffInHinglishIsNotAYes(String text) {
        String id = start("AWB1");
        say(id, "i want to return this");

        say(id, text);

        assertThat(TMS.writes).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"RETURN", "PAY_ONLINE"})
    void aModelsSecondWishCannotTakeOverTheYesToDidYouMean(String other) {
        llm.answer = new Label(List.of(Label.Intent.RESCHEDULE, Label.Intent.valueOf(other)), "tomorrow", "evening",
                null);
        String id = start("AWB1");

        say(id, "after my shift ends");
        say(id, "yes");

        assertThat(TMS.writes).containsExactly("reattempt");
    }

    // ---- Stop word before or after the message word ----

    @ParameterizedTest
    @ValueSource(strings = {"बंद करो ये मैसेज भेजना", "बंद कीजिए मुझे मैसेज भेजना", "मत भेजो ये मैसेज", "बंद करो ये कॉल",
        "मत करो मुझे कॉल", "band karo ye msg bhejna", "band kar do mujhe message karna", "mat bhejo mujhe ye msg",
        "band karo ye call", "all these messages stop now", "these msgs, please stop",
        "நிறுத்துங்க இந்த மெசேஜ்", "அனுப்பாதீங்க இனி மெசேஜ்", "பண்ணாதீங்க எனக்கு கால்"})
    void theStopWordMayComeFirstOrLast(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @ParameterizedTest
    @ValueSource(strings = {"don't stop messaging me", "मैसेज भेजना बंद मत करो", "बंद मत करो ये मैसेज भेजना",
        "messages band mat karo", "மெசேஜ் அனுப்புவதை நிறுத்தாதீங்க", "आपने मैसेज भेजना बंद कर दिया",
        "why did the messages stop", "घंटी मत करो मैसेज करो", "मकान 5, बंद गली, बस स्टॉप के पास", "gate band karo aur message karo",
        "பேருந்து நிறுத்தம் அருகில் மெசேஜ் அனுப்புங்க", "kitne message bhejte ho, pareshan ho gaya"})
    void complaintsAddressesAndKeepWritingDoNotOptOut(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).doesNotContain("opt-out");
    }

    // ---- A condition is asked about, never booked ----

    @ParameterizedTest
    @ValueSource(strings = {"if I am home tomorrow evening then come", "if possible come tomorrow evening",
        "tomorrow evening maybe", "tomorrow evening, depends on my office",
        "agar kal ghar pe raha to shaam ko bhej sakte ho kya", "अगर घर पर रहा तो कल शाम को भेज देना",
        "நாளை மாலை வீட்டில் இருந்தா கொடுங்க", "நாளை மாலை வந்தால் வாங்கிக்கிறேன்",
        "நாளை மாலை முடிஞ்சா வாங்க"})
    void aConditionIsAskedAboutAndBookedOnlyOnYes(String text) {
        String id = start("AWB1");

        say(id, text);
        assertThat(TMS.writes).isEmpty();

        say(id, "yes");
        assertThat(TMS.writes).containsExactly("reattempt");
    }

    @ParameterizedTest
    @ValueSource(strings = {"நாளை மாலை வந்து கொடுங்க", "please come tomorrow evening", "kal shaam ko bhej do"})
    void aPlainRequestIsStillBookedAtOnce(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).containsExactly("reattempt");
    }

    @Test
    void aTamilConditionBesideAStopBooksNothing() {
        say(start("AWB1"), "நாளை மாலை இருந்தா வாங்க. மெசேஜ் அனுப்பாதீங்க");

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @ParameterizedTest
    @ValueSource(strings = {"मैसेज भेजना बंद कर दीजिए", "मैसेज बंद कर दीजिए", "कृपया मैसेज करना बंद कर दीजिए",
        "अब मैसेज बंद कर दीजिये", "मुझे मैसेज भेजना बंद कर दीजिए", "मैसेज भेजना बंद कर दिजिए",
        "मैसेज मत भेजो ना बंद करो", "msg mat bhejo na band karo"})
    void aPoliteHindiStopStillOptsOut(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @ParameterizedTest
    @ValueSource(strings = {"घंटी मत करो मैसेज कर देना", "घंटी मत करो फोन करना", "गेट पर शोर मत करो कॉल कर लेना",
        "गेट बंद करो मैसेज करना", "gate band karo please msg before coming",
        "பார்சலை அனுப்ப வேண்டாம் மெசேஜ் போதும்", "when will these messages stop"})
    void anInstructionAboutTheDoorIsNotAStop(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).doesNotContain("opt-out");
    }

    @ParameterizedTest
    @ValueSource(strings = {"நாளை மாலை பணம் கிடைச்சா வாங்க", "நாளை மாலை லீவு கெடைச்சா வாங்க",
        "நாளை மாலை வேலை சீக்கிரம் முடிச்சா வாங்க", "நாளை மாலை மழை பெய்யலைனா வாங்க"})
    void moreSpokenTamilConditionsAreAskedAbout(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"मैसेज भेजना बंद क्यों नहीं करते", "मैसेज बंद कर दिया जाए", "मैसेज भेजना बंद कर दिए जाएं", "संदेश बंद कर दी जाए",
        "मैसेज भेजना बंद कर दिया जाय", "मैसेज बंद कर दिया करो", "bar bar mat karo message kar ke",
        "mat karo msg kar ke disturb", "na bhejo koi message kar ke", "mat bhejo msg bhej bhej ke pareshan kar diya",
        "मैसेज भेजना बंद ना करो तो शिकायत करूँगा"})
    void everyStopThatWorkedBeforeStillWorks(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).containsExactly("opt-out");
    }

    @ParameterizedTest
    @ValueSource(strings = {"मैसेज भेजना बंद मत करना मुझे तो अपडेट चाहिए",
        "मैसेज भेजना बंद न करें मुझे तो जानकारी चाहिए", "भेजना बंद मत करना वो तो जरूरी है", "call mt karo msg karo",
        "bell mt karo msg kar do"})
    void keepWritingWithALaterWordOrAShortFormIsNotAStop(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).doesNotContain("opt-out");
    }

    // ---- Paying online on a condition is asked about, never switched ----

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "if I am home I will pay by UPI|yes",
        "agar ghar pe raha to UPI se pay karunga|haan",
        "अगर घर पर रहा तो ऑनलाइन पेमेंट करूँगा|हाँ",
        "வீட்டில் இருந்தா UPI-ல பணம் கட்டுறேன்|ஆம்"})
    void aConditionalOfferToPayOnlineAsksFirstAndSwitchesOnYes(String text, String yes) {
        String id = start("AWB1");

        say(id, text);
        assertThat(TMS.writes).isEmpty();

        say(id, yes);
        assertThat(TMS.writes).containsExactly("payment-mode");
    }

    @ParameterizedTest
    @ValueSource(strings = {"I will pay online", "UPI se pay karunga", "ऑनलाइन पेमेंट करूँगा",
        "UPI-ல பணம் கட்டுறேன்"})
    void aPlainOfferToPayOnlineStillSwitchesDirectly(String text) {
        say(start("AWB1"), text);

        assertThat(TMS.writes).containsExactly("payment-mode");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ok if I am home", "no", "maybe"})
    void onlyAClearYesSwitchesAfterAConditionalOffer(String answer) {
        String id = start("AWB1");
        say(id, "if I am home I will pay by UPI");

        say(id, answer);

        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void aConditionalDayAndPaymentAskOneQuestionAndTheYesOnlyBooks() {
        String id = start("AWB1");

        String reply = say(id, "if I am home tomorrow evening I will pay by UPI");
        assertThat(TMS.writes).isEmpty();
        assertThat(reply).doesNotContain("payment link").contains("25 Dec");

        say(id, "yes");
        assertThat(TMS.writes).containsExactly("reattempt");
    }

    @Test
    void aModelsSecondWishCannotTakeOverTheYesToTheConditionalPayment() {
        llm.answer = new Label(List.of(Label.Intent.RETURN), null, null, null);
        String id = start("AWB1");

        say(id, "if I am home I will pay by UPI, mere paise khatam hain");
        say(id, "yes");

        assertThat(TMS.writes).doesNotContain("rto");
    }

    @Test
    void anAddressDoesNotBringASecondQuestionBack() {
        String id = start("AWB1");

        String reply = say(id, "if I am home tomorrow evening I will pay by UPI. "
                + "Address: Flat 5, Green Park, near SBI ATM, 600020");

        assertThat(reply).doesNotContain("payment link").contains("25 Dec");
        say(id, "yes");
        assertThat(TMS.writes).containsExactly("address", "reattempt");
    }
}
