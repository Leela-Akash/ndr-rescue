package com.ndrrescue;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The demo password is public: nothing that says where a customer lives may show to it, in any language. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.context.annotation.Import(EvalFlowTest.FixedClock.class)
class DemoMaskingTest {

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

    @BeforeEach
    void clean() {
        TMS.reset();
        db.sql("TRUNCATE conversations, messages, decisions, events").update();
    }

    private String start() {
        return http.postForObject("/api/eval/conversations", Map.of("awb", "AWB1", "tms_api_key", FakeTms.KEY),
                JsonNode.class).get("conversation_id").asText();
    }

    private void say(String id, String text) {
        http.postForObject("/api/eval/conversations/" + id + "/messages", Map.of("text", text), JsonNode.class);
    }

    private String demo(String path) {
        return http.withBasicAuth("demo", "rescue-demo").getForObject(path, String.class);
    }

    /** The address is asked for piece by piece, so the landmark arrives alone, with no address word in it. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "new address Flat 9, Sea View, 600020 | why?       | Lotus Medicals",
            "naya address flat 9, Sea View, 600020 | kyun?     | Sharma Kirana",
            "नया पता: मकान 9, सी व्यू, 600020 | क्यों?          | गुप्ता मेडिकल",
            "புதிய முகவரி: வீட்டு எண் 9, சீ வியூ, 600020 | ஏன்? | முருகன் ஸ்டோர்ஸ்"})
    void aBareLandmarkIsHiddenFromTheDemoLogin(String address, String aside, String landmark) {
        String id = start();
        say(id, address);
        say(id, aside);
        say(id, landmark);
        say(id, "tomorrow morning");

        String chat = demo("/console/chats/" + id);

        assertThat(chat).doesNotContain(landmark, "Sea View", "सी व्यू", "சீ வியூ", "600020");
        assertThat(chat).contains("[address hidden]", "tomorrow morning");
        assertThat(demo("/console")).doesNotContain(landmark, "600020");
        assertThat(http.withBasicAuth("ops", PASSWORD).getForObject("/console/chats/" + id, String.class))
                .contains(landmark);
    }

    private void reply(String id, String text) {
        db.sql("INSERT INTO messages (conversation_id, direction, body, by_ops) VALUES (?::uuid, 'OUT', ?, true)")
                .params(id, text).update();
    }

    /** The reader knows address words that the model masker's list does not. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "shop 14, Lotus Arcade, Anna Salai | Lotus Arcade",
            "फ्लैट 4, लोटस आर्केड              | लोटस आर्केड",
            "பிளாட் 4, லோட்டஸ்                  | லோட்டஸ்"})
    void anAddressGivenUnaskedIsHiddenFromItsFirstMessage(String said, String name) {
        String id = start();
        say(id, said);

        assertThat(demo("/console/chats/" + id)).doesNotContain(name).contains("[address hidden]");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "villa 12, Palm Meadows, 60002                        | Shiv Sagar hotel",
            "new address Flat 9, Sea View, near City Mall, 600020 | no, it is Lotus Towers by SBI ATM",
            "new address Flat 9, Sea View, near City Mall, 999999 | Shiv Sagar hotel"})
    void whatFollowsAnAddressStaysHidden(String address, String later) {
        String id = start();
        say(id, address);
        say(id, later);

        assertThat(demo("/console/chats/" + id)).doesNotContain(later, "Sea View", "Palm Meadows");
    }

    @ParameterizedTest
    @CsvSource({"Please tell me your landmark", "where exactly?"})
    void theAnswerToTheDesksQuestionIsHidden(String question) {
        String id = start();
        reply(id, question);
        say(id, "SBI ATM, Anna Salai");

        assertThat(demo("/console/chats/" + id)).doesNotContain("SBI ATM", "Anna Salai");
    }

    /** The buttons' words are published, so showing them reveals nothing. */
    @ParameterizedTest
    @CsvSource({"please stop messaging me", "I never ordered this", "மோசமான சேவை"})
    void aPublishedButtonWithNoAddressStaysReadable(String button) {
        String said = button.equals("மோசமான சேவை") ? "ரொம்ப தொல்லை, வேஸ்ட் சேவை" : button;
        String id = start();
        say(id, "new address Flat 9, Sea View, near City Mall, 600020");
        say(id, said);

        String chat = demo("/console/chats/" + id);

        assertThat(chat).contains(said).doesNotContain("Sea View", "600020");
        assertThat(chat).contains("Done! Address saved: [address hidden]");
    }

    @ParameterizedTest
    @CsvSource({"please stop messaging me at Lotus Towers", "I never ordered this, try Sharma Sweets"})
    void anythingAddedToAButtonsWordsIsStillHidden(String said) {
        String id = start();
        say(id, "new address Flat 9, Sea View, near City Mall, 600020");
        say(id, said);

        assertThat(demo("/console/chats/" + id)).doesNotContain("Lotus", "Sharma");
    }

    @Test
    void theReadBackIsCutAtTheEarliestOpeningSoNothingBeforeALaterOneSurvives() {
        String reply = "Ho gaya. Address save ho gaya: Flat 9 Sea View Done! Address saved: x";

        assertThat(com.ndrrescue.chat.Screen.withoutTheAddress(reply)).doesNotContain("Sea View");
    }

    /** An address-problem chat may get the address unasked, in words no list knows. */
    @ParameterizedTest
    @CsvSource({"Lotus Medicals ke saamne wala", "लोटस स्टोर वाली इमारत", "லோட்டஸ் கடை பக்கம்"})
    void inAnAddressChatUnrecognisedWordsAreHiddenFromTheStart(String said) {
        TMS.reason("ADDRESS_ISSUE");
        String id = start();
        say(id, said);
        say(id, "yes");

        assertThat(demo("/console/chats/" + id)).doesNotContain(said).contains("[address hidden]", ">yes<");
    }
}
