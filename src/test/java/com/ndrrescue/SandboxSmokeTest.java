package com.ndrrescue;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Opt-in check against the real sandbox: {@code mvn test -Dsandbox=true -Dtest=SandboxSmokeTest}.
 * It creates its own test NDR and prints the TMS timeline as proof of a single booking.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfSystemProperty(named = "sandbox", matches = "true")
class SandboxSmokeTest {

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.database-url", () -> EvalFlowTest.start().getJdbcUrl("postgres", "postgres"));
        registry.add("app.eval-enabled", () -> true);
        registry.add("app.secret", () -> "local-smoke-secret-not-used-anywhere");
    }

    @Autowired TestRestTemplate http;

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void englishRescheduleBooksOnceOnTheRealSandbox() throws Exception {
        String key = Files.readAllLines(Path.of(".env")).stream()
                .filter(line -> line.startsWith("TMS_API_KEY="))
                .map(line -> line.substring(line.indexOf('=') + 1).trim())
                .findFirst().orElseThrow();
        String awb = tms(key, "/v1/sandbox/ndr",
                "{\"reason_code\":\"CUSTOMER_NOT_REACHABLE\",\"language\":\"en\",\"customer_name\":\"Test Customer\"}")
                .get("awb").asText();

        JsonNode started = post("/api/eval/conversations", Map.of("awb", awb, "tms_api_key", key));
        String id = started.get("conversation_id").asText();
        System.out.println("AGENT    " + text(started));
        for (String message : new String[] {"Sorry I missed the call. Please come tomorrow evening.", "Yes, correct"}) {
            System.out.println("CUSTOMER " + message);
            System.out.println("AGENT    " + text(post("/api/eval/conversations/" + id + "/messages",
                    Map.of("text", message))));
        }

        JsonNode shipment = tms(key, "/v1/shipments/" + awb, null);
        System.out.println("TMS      status=" + shipment.get("status").asText() + " timeline=" + shipment.get("timeline"));
        assertThat(shipment.get("timeline").findValuesAsText("event"))
                .filteredOn("REATTEMPT_SCHEDULED"::equals).hasSize(1);
    }

    private JsonNode post(String path, Object body) {
        return http.postForObject(path, body, JsonNode.class);
    }

    private static String text(JsonNode response) {
        return response.get("messages").get(0).get("text").asText();
    }

    private JsonNode tms(String key, String path, String body) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("https://d2fx6o52qv8n2b.cloudfront.net" + path))
                .header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json");
        if (body != null) {
            request.POST(HttpRequest.BodyPublishers.ofString(body));
        }
        for (int attempt = 0; ; attempt++) {
            HttpResponse<String> response = HttpClient.newHttpClient()
                    .send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 == 2 || attempt == 3) {
                return json.readTree(response.body());
            }
            Thread.sleep(2000);
        }
    }
}
