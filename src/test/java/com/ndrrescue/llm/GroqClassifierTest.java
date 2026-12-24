package com.ndrrescue.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GroqClassifierTest {

    private final ObjectMapper json = new ObjectMapper();
    private final List<String> asked = new ArrayList<>();
    private final List<String> bodies = new ArrayList<>();
    private HttpServer server;
    private String exhausted = "";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String model = json.readTree(body).path("model").asText();
            asked.add(model);
            bodies.add(body);
            if (exhausted.contains(model)) {
                exchange.getResponseHeaders().add("retry-after", "600");
                exchange.sendResponseHeaders(429, -1);
            } else {
                byte[] answer = ("{\"choices\":[{\"message\":{\"content\":"
                        + "\"{\\\"intents\\\":[\\\"RETURN\\\",\\\"MADE_UP\\\"],\\\"day\\\":null,\\\"slot\\\":null}\"}}]}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, answer.length);
                exchange.getResponseBody().write(answer);
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private GroqClassifier classifier(String key) {
        return new GroqClassifier(json, "http://127.0.0.1:" + server.getAddress().getPort(), key,
                List.of("first", "second", "third"),
                (model, prompt, completion) -> { });
    }

    @Test
    void movesToTheNextModelOn429AndLeavesTheFirstAlone() {
        exhausted = "first";
        GroqClassifier groq = classifier("k");

        assertThat(groq.classify("send it back")).map(Label::intents).contains(List.of(Label.Intent.RETURN));
        assertThat(groq.classify("send it back")).isPresent();

        assertThat(asked).containsExactly("first", "second", "second");
    }

    @Test
    void givesUpAtOnceWhenEveryModelIsOutOfQuota() {
        exhausted = "first second third";
        GroqClassifier groq = classifier("k");

        long started = System.nanoTime();
        assertThat(groq.classify("hello")).isEmpty();
        assertThat(groq.classify("hello")).isEmpty();

        assertThat(asked).containsExactly("first", "second", "third");
        assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(3_000);
    }

    @Test
    void doesNothingWithoutAKey() {
        assertThat(classifier("").classify("hello")).isEmpty();
        assertThat(asked).isEmpty();
    }

    @Test
    void masksNumbersAndHoldsBackAddresses() {
        assertThat(Masker.mask("call 98765 43210 or a.b@c.com")).isEqualTo("call [number] or [email]");
        assertThat(Masker.holdBack("leave it near the temple")).isTrue();
        assertThat(Masker.holdBack("घर के पास छोड़ दो")).isTrue();
        assertThat(Masker.holdBack("९८७६ pe call karo")).isTrue();
        assertThat(Masker.holdBack("I will be home after lunch")).isFalse();
    }

    @Test
    void holdsBackLandmarkWordsInEveryScript() {
        for (String text : List.of("Lakshmi Nivas, Ganesh mandir ke bagal, Koramangala",
                "लक्ष्मी निवास, शिव मंदिर के नज़दीक", "ஸ்ரீ லட்சுமி இல்லம், பிள்ளையார் கோவில் பின்புறம்")) {
            assertThat(Masker.holdBack(text)).as(text).isTrue();
        }
    }
}
