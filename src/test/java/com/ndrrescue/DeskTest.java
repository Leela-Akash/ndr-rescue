package com.ndrrescue;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.ndrrescue.chat.ConversationService;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;

/** What the desk does with a chat: the queue, "handled", closed and opted-out chats, and honest counts. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.context.annotation.Import(EvalFlowTest.FixedClock.class)
class DeskTest {

    static final FakeTms TMS = new FakeTms();
    static final io.zonky.test.db.postgres.embedded.EmbeddedPostgres DB = EvalFlowTest.start();
    private static final String PASSWORD = "console-test-password";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.database-url", () -> DB.getJdbcUrl("postgres", "postgres"));
        registry.add("app.tms.base-url", TMS::url);
        registry.add("app.tms.retry-every-ms", () -> 3_600_000);
        registry.add("app.tms.calls-per-minute", () -> 100_000);
        registry.add("app.eval-enabled", () -> true);
        registry.add("app.secret", () -> "test-secret-that-is-long-enough-000");
        registry.add("app.console.password", () -> PASSWORD);
    }

    @AfterAll
    static void stop() throws IOException {
        TMS.close();
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcClient db;
    @Autowired ConversationService conversations;

    @BeforeEach
    void clean() {
        TMS.reset();
        db.sql("TRUNCATE conversations, messages, decisions, events").update();
    }

    private UUID start(String source) {
        return conversations.start(FakeTms.KEY, "AWB1", source).orElseThrow().conversationId();
    }

    private void say(UUID id, String text) {
        conversations.handle(id, text);
    }

    private String page(String path) {
        return http.withBasicAuth("ops", PASSWORD).getForObject(URI.create(http.getRootUri() + path), String.class);
    }

    private String chat(UUID id) {
        return page("/console/chats/" + id);
    }

    private static String section(String page, String id) {
        int from = page.indexOf("id=\"" + id + "\"");
        return page.substring(from, page.indexOf("</section>", from));
    }

    private String queue() {
        return section(page("/console"), "queue");
    }

    private int markHandled(String user, String password, UUID id) {
        return post(user, password, id, new LinkedMultiValueMap<>());
    }

    private int post(String user, String password, UUID id, LinkedMultiValueMap<String, String> form) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        return http.withBasicAuth(user, password)
                .postForEntity("/console/chats/" + id + "/handled",
                        new HttpEntity<>(form, headers), String.class)
                .getStatusCode().value();
    }

    private UUID needingAPerson(String source) {
        UUID id = start(source);
        db.sql("UPDATE conversations SET needs_human = true WHERE id = ?").param(id).update();
        return id;
    }

    @Test
    void anAddressCorrectionWaitsForAPersonUntilTheNewAddressIsSaved() {
        UUID id = start("EVAL");
        say(id, "New address: Flat 12, Green Park, near SBI ATM, 560038");
        assertThat(queue()).doesNotContain("AWB1");

        say(id, "sorry, flat 21 not 12");

        assertThat(queue()).contains("AWB1", "Address correction: the saved address has not changed");
        assertThat(chat(id)).contains("Needs a person", "the saved address has not changed yet");

        say(id, "Flat 21, Green Park, near SBI ATM, 560038");

        assertThat(queue()).doesNotContain("AWB1");
    }

    @Test
    void aCorrectionTheDeskDealtWithLeavesTheQueue() {
        UUID id = start("EVAL");
        say(id, "New address: Flat 12, Green Park, near SBI ATM, 560038");
        say(id, "sorry, flat 21 not 12");

        assertThat(markHandled("ops", PASSWORD, id)).isLessThan(400);

        assertThat(queue()).doesNotContain("AWB1");
    }

    @Test
    void anUnsureReturnReachesTheDeskWithItsReason() {
        UUID id = start("EVAL");
        say(id, "i want to return this");
        say(id, "i said i never ordered it");
        assertThat(queue()).doesNotContain("AWB1");

        say(id, "no really, i didnt order anything");

        assertThat(queue()).contains("AWB1", "Return asked for but not confirmed");
        assertThat(chat(id)).contains("the parcel is not marked for return");
    }

    @Test
    void handledLeavesTheQueueIsOnTheTimelineAndTouchesNothingElse() {
        UUID id = needingAPerson("EVAL");
        assertThat(queue()).contains("AWB1", "Mark as handled");

        assertThat(markHandled("ops", PASSWORD, id)).isLessThan(400);

        assertThat(queue()).contains("Nothing is waiting");
        assertThat(chat(id)).contains("Marked as handled by the ops desk", ">Handled<");
        assertThat(TMS.writes).isEmpty();
        assertThat(conversations.takenOver(id)).isFalse();
    }

    @Test
    void theDemoLoginCanMarkOnlyDemoChatsAsHandled() {
        UUID graded = needingAPerson("EVAL");
        assertThat(markHandled("demo", "rescue-demo", graded)).isEqualTo(403);
        assertThat(queue()).contains("AWB1");

        assertThat(markHandled("demo", "rescue-demo", needingAPerson("WEB"))).isLessThan(400);
    }

    @Test
    void aNewCustomerMessageBringsAHandledChatBack() {
        UUID id = needingAPerson("EVAL");
        markHandled("ops", PASSWORD, id);
        assertThat(queue()).contains("Nothing is waiting");

        say(id, "hello?");

        assertThat(queue()).contains("AWB1");
    }

    @Test
    void aNewFailedWriteBringsAHandledChatBack() {
        UUID id = needingAPerson("EVAL");
        markHandled("ops", PASSWORD, id);
        assertThat(queue()).contains("Nothing is waiting");

        db.sql("INSERT INTO decisions (id, conversation_id, key_hash, awb, kind, body, status) "
                        + "SELECT ?, id, key_hash, awb, 'REATTEMPT', '{}', 'FAILED' FROM conversations WHERE id = ?")
                .params(UUID.randomUUID(), id).update();

        assertThat(queue()).contains("AWB1", "not confirmed by the TMS");
    }

    private void write(UUID id, String status) {
        db.sql("INSERT INTO decisions (id, conversation_id, key_hash, awb, kind, body, status) "
                        + "SELECT ?, id, key_hash, awb, 'REATTEMPT', '{}', ? FROM conversations WHERE id = ?")
                .params(UUID.randomUUID(), status, id).update();
    }

    private void writesBecome(String status) {
        db.sql("UPDATE decisions SET status = ?, updated_at = now() + interval '1 second'").param(status).update();
    }

    @Test
    void aWriteThatWasInFlightAndThenWentUnconfirmedBringsTheChatBack() {
        UUID id = needingAPerson("EVAL");
        write(id, "PENDING");
        markHandled("ops", PASSWORD, id);
        assertThat(queue()).contains("Nothing is waiting");

        writesBecome("UNKNOWN");

        assertThat(queue()).contains("AWB1", "not confirmed by the TMS");
    }

    @Test
    void retryingAWriteTheDeskAlreadyKnewAboutDoesNotBringTheChatBack() {
        UUID id = needingAPerson("EVAL");
        write(id, "UNKNOWN");
        markHandled("ops", PASSWORD, id);

        writesBecome("UNKNOWN");

        assertThat(queue()).contains("Nothing is waiting");
    }

    @Test
    void aSilentChatComesBackWhenTheCustomerFinallyReplies() {
        UUID id = start("EVAL");
        db.sql("UPDATE conversations SET reminded_at = now() - interval '31 minutes'").update();
        assertThat(queue()).contains("No reply after the reminder");
        markHandled("ops", PASSWORD, id);
        assertThat(queue()).contains("Nothing is waiting");

        say(id, "tomorrow morning");

        assertThat(queue()).contains("AWB1", "wrote again");
    }

    @Test
    void aClickOnAnOldPageCannotDismissAMessageThatPageNeverShowed() {
        UUID id = needingAPerson("EVAL");
        long seen = System.currentTimeMillis() - 60_000;
        say(id, "hello?");
        LinkedMultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("seen", Long.toString(seen));

        post("ops", PASSWORD, id, form);

        assertThat(queue()).contains("AWB1", "name=\"seen\"");
    }

    @Test
    void onlyAChatThatIsWaitingCanBeMarked() {
        UUID id = start("EVAL");

        markHandled("ops", PASSWORD, id);

        assertThat(chat(id)).doesNotContain("Marked as handled");
    }

    @Test
    void theReasonShownIsTheOneThatApplies() {
        UUID id = needingAPerson("EVAL");
        assertThat(queue()).contains("The brand does not allow the change").doesNotContain("Parcel closed");

        db.sql("INSERT INTO events (key_hash, awb, type, detail) "
                + "SELECT key_hash, awb, 'SHIPMENT_CLOSED', 'no more changes' FROM conversations WHERE id = ?")
                .param(id).update();

        assertThat(queue()).contains("Parcel closed, no more changes").doesNotContain("brand does not allow");
    }

    @Test
    void aClosedParcelsChatDoesNotSayTheAgentIsReplying() {
        TMS.deskReturns();
        UUID id = start("EVAL");

        assertThat(chat(id)).contains("Parcel closed, no more changes").doesNotContain("The agent is replying");
    }

    @Test
    void aChatSomeoneHasIsShownBelowTheOnesNobodyPickedUp() {
        UUID taken = start("EVAL");
        db.sql("UPDATE conversations SET awb = 'TAKEN' WHERE id = ?").param(taken).update();
        conversations.takeOver(taken, true);
        UUID waiting = start("EVAL");
        db.sql("UPDATE conversations SET awb = 'WAITING', needs_human = true, created_at = now() - interval '1 day' "
                + "WHERE id = ?").param(waiting).update();

        String queue = queue();

        assertThat(queue).contains("With a person", "class=\"with-person\"");
        assertThat(queue.indexOf("WAITING")).isLessThan(queue.indexOf("TAKEN"));
        assertThat(queue).containsPattern("class=\"count\">1<");
    }

    @Test
    void resultsComeFirstAndOnlyTheNewestFiveWait() {
        for (int i = 0; i < 7; i++) {
            UUID id = needingAPerson("EVAL");
            db.sql("UPDATE conversations SET awb = ?, created_at = now() - make_interval(mins => ?) WHERE id = ?")
                    .params("W" + i, 100 - i, id).update();
        }
        String page = page("/console");

        assertThat(page.indexOf("id=\"numbers-title\"")).isLessThan(page.indexOf("id=\"queue\""));
        assertThat(section(page, "queue")).contains(">W6<", ">W2<", "newest 5").doesNotContain(">W1<", ">W0<");
    }

    private static int card(String page, String name) {
        Matcher card = Pattern.compile(name + "</dt>\\s*<dd[^>]*>(\\d+)").matcher(page);
        assertThat(card.find()).isTrue();
        return Integer.parseInt(card.group(1));
    }

    private static int found(String page) {
        Matcher found = Pattern.compile("(\\d+) found").matcher(section(page, "all"));
        assertThat(found.find()).as("a count of matches").isTrue();
        return Integer.parseInt(found.group(1));
    }

    @ParameterizedTest
    @CsvSource({"Rescued, RESCUED, 2", "Returning, RETURNING, 1"})
    void theCardAndTheFilterAlwaysGiveTheSameNumber(String name, String status, int expected) {
        say(start("EVAL"), "tomorrow morning");
        UUID taken = start("EVAL");
        db.sql("UPDATE conversations SET done_kind = 'ADDRESS', awb = 'OTHER' WHERE id = ?").param(taken).update();
        conversations.takeOver(taken, true);
        UUID returned = start("WEB");
        db.sql("UPDATE conversations SET done_kind = 'RTO', opted_out = true WHERE id = ?").param(returned).update();
        UUID closedLater = needingAPerson("EVAL");
        db.sql("UPDATE conversations SET done_kind = 'REATTEMPT' WHERE id = ?").param(closedLater).update();

        // Last: a STOP covers the whole shipment, so later chats about it would start opted out.
        UUID optedOut = start("EVAL");
        say(optedOut, "send me the payment link");
        say(optedOut, "please stop messaging me");

        String all = page("/console");
        assertThat(card(all, "Resolved")).isEqualTo(3);
        String filtered = page("/console?status=" + status);
        assertThat(found(filtered)).isEqualTo(expected);
        if (status.equals("RESCUED")) {
            assertThat(card(all, "Rescued")).isEqualTo(expected);
        }
        String web = page("/console?source=WEB&status=" + status);
        assertThat(found(web)).isEqualTo(status.equals("RESCUED") ? card(web, "Rescued") : 1);
    }

    @Test
    void anOptedOutChatListsEverythingThatWasSaved() {
        UUID id = start("EVAL");
        say(id, "tomorrow morning");
        say(id, "new address Flat 9, Sea View, near City Mall, 600020");
        say(id, "send me the payment link");
        say(id, "please stop messaging me");

        assertThat(chat(id)).contains("Opted out · delivery booked, address saved, payment link sent");
    }

    @Test
    void anOptedOutChatOffersNothingToSend() {
        UUID id = start("WEB");
        say(id, "please stop messaging me");

        assertThat(chat(id)).contains("This customer opted out. Nobody can message them.")
                .doesNotContain(">Take over<", "Send as customer", "Send reply", "Mark as handled");
    }

    @Test
    void theDeskCannotSendAnythingAfterStop() {
        UUID id = start("WEB");
        conversations.takeOver(id, true);
        say(id, "please stop messaging me");
        int before = db.sql("SELECT count(*) FROM messages").query(Integer.class).single();

        conversations.opsReply(id, "one more thing");

        assertThat(db.sql("SELECT count(*) FROM messages").query(Integer.class).single()).isEqualTo(before);
    }

    private void resolvedAfter(String source, int minutes) {
        UUID id = start(source);
        db.sql("UPDATE conversations SET created_at = now() - make_interval(mins => ?) WHERE id = ?")
                .params(minutes, id).update();
        db.sql("INSERT INTO decisions (id, conversation_id, key_hash, awb, kind, body, status) "
                        + "SELECT ?, id, key_hash, awb, 'PAYMENT', '{}', 'SUCCEEDED' FROM conversations WHERE id = ?")
                .params(UUID.randomUUID(), id).update();
    }

    @Test
    void theMedianIgnoresTestApiChatsAndWaitsForEnoughOthers() {
        for (int i = 0; i < 10; i++) {
            resolvedAfter("EVAL", 1);
        }
        for (int minutes : new int[] {4, 4, 6, 30}) {
            resolvedAfter("WEB", minutes);
        }
        assertThat(page("/console")).containsPattern("Time to resolve</dt>\\s*<dd[^>]*>not enough chats yet")
                .contains("Demo chats, answered in seconds. Real customers will take longer.");

        resolvedAfter("FEED", 6);

        // The median of 4, 4, 6, 6, 30 is 6; the average would be 10.
        assertThat(page("/console")).containsPattern("Time to resolve</dt>\\s*<dd[^>]*>6\\.0 min");
    }

    @Test
    void bigRupeeFiguresHaveSeparators() {
        for (int i = 0; i < 10; i++) {
            UUID id = start("EVAL");
            db.sql("UPDATE conversations SET done_kind = 'REATTEMPT' WHERE id = ?").param(id).update();
        }

        assertThat(page("/console")).contains("up to ₹1,500–2,000");
    }

    @Test
    void theModelLineIsInPlainWords() {
        assertThat(page("/console")).contains("Language model not connected").doesNotContain("Model key");
    }

    private List<String> replies(UUID id, String text) {
        return conversations.handle(id, text).orElseThrow();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "I want to talk to a person|our team can see this chat",
        "call centre se baat karni hai|Hamari team ye chat dekh sakti hai",
        "मुझे किसी व्यक्ति से बात करनी है|हमारी टीम यह चैट देख सकती है",
        "எனக்கு ஒரு நபரிடம் பேச வேண்டும்|எங்கள் குழு இந்த உரையாடலைப் பார்க்க முடியும்"})
    void askingForAPersonQueuesTheChatAndWritesNothing(String text, String expected) {
        UUID id = start("WEB");

        assertThat(replies(id, text)).singleElement().asString().contains(expected);

        assertThat(queue()).contains("AWB1", "Customer asked for a person");
        assertThat(chat(id)).contains("Customer asked to talk to a person");
        assertThat(TMS.writes).isEmpty();
        assertThat(conversations.takenOver(id)).isFalse();
    }

    @Test
    void theAgentStillBooksAfterAPersonWasAskedFor() {
        UUID id = start("WEB");
        replies(id, "I want to talk to a person");

        assertThat(replies(id, "tomorrow morning")).singleElement().asString().startsWith("Done!");

        assertThat(TMS.writes).hasSize(1);
        assertThat(queue()).contains("AWB1", "Customer asked for a person");
    }

    @Test
    void aRequestInTheSameMessageIsDoneToo() {
        UUID id = start("WEB");

        assertThat(replies(id, "deliver tomorrow morning, and I want to talk to a person")).singleElement().asString()
                .contains("our team can see this chat", "Done!").doesNotContain("You can also give");

        assertThat(TMS.writes).hasSize(1);
        assertThat(queue()).contains("Customer asked for a person");
    }

    @Test
    void stopStillWinsOverAskingForAPerson() {
        UUID id = start("WEB");

        assertThat(replies(id, "I want to talk to a person. stop messaging me")).singleElement().asString()
                .contains("opted out").doesNotContain("team can see");

        assertThat(queue()).contains("Nothing is waiting");
        assertThat(replies(id, "I want to talk to a person")).isEmpty();
    }

    @Test
    void anOpenReturnQuestionIsDroppedWhenAPersonIsAskedFor() {
        UUID id = start("WEB");
        replies(id, "cancel the order");
        replies(id, "yes, I want to talk to a person");
        replies(id, "ok");

        assertThat(TMS.writes).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Yes cancel it, but I want to talk to a person first",
        "haan return kar do, lekin pehle mujhe customer care se baat karni hai",
        "yes return it. I want to talk to a person"})
    void anOpenReturnIsNeverConfirmedBesideARequestForAPerson(String text) {
        UUID id = start("WEB");
        replies(id, "cancel the order");

        replies(id, text);

        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void whatIsWantedOnlyAfterTalkingIsNotDoneYet() {
        UUID id = start("WEB");

        replies(id, "I want to talk to a person first, then deliver tomorrow morning");

        assertThat(TMS.writes).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "I will pay online, if not possible I want to talk to a person",
        "deliver tomorrow morning, maybe I want to talk to a person"})
    void aConditionalMessageWritesNothingBesideARequestForAPerson(String text) {
        UUID id = start("WEB");

        replies(id, text);

        assertThat(TMS.writes).isEmpty();
    }

    @Test
    void theReasonDoesNotStayAfterItWasHandled() {
        UUID id = start("EVAL");
        replies(id, "I want to talk to a person");
        markHandled("ops", PASSWORD, id);

        replies(id, "thanks");

        assertThat(queue()).contains("wrote again after it was handled").doesNotContain("asked for a person",
                "brand does not allow");
    }

    @Test
    void aClosedParcelInvitesNoDeliveryDay() {
        TMS.deskReturns();
        UUID id = start("WEB");

        assertThat(replies(id, "I want to talk to a person")).singleElement().asString()
                .contains("our team can see this chat").doesNotContain("delivery day");

        assertThat(queue()).contains("Customer asked for a person");
    }

    @Test
    void askingAgainAfterItWasHandledBringsItBack() {
        UUID id = start("EVAL");
        replies(id, "I want to talk to a person");
        markHandled("ops", PASSWORD, id);
        assertThat(queue()).contains("Nothing is waiting");

        replies(id, "customer care please");

        assertThat(queue()).contains("Customer asked for a person");
    }

    @Test
    void theEvalEndpointStillAnswers() {
        assertThat(http.postForObject("/api/eval/conversations",
                Map.of("awb", "AWB1", "tms_api_key", FakeTms.KEY), JsonNode.class).has("conversation_id")).isTrue();
    }
}
