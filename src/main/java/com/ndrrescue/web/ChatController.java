package com.ndrrescue.web;

import com.ndrrescue.chat.ConversationService;
import com.ndrrescue.console.DemoTimeline;
import com.ndrrescue.tms.TmsClient;
import com.ndrrescue.tms.TmsException;
import com.ndrrescue.write.KeyVault;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;

/**
 * The public demo chat: it stands in for WhatsApp, which the sandbox does not have. It only ever
 * reads or writes chats it started itself, on this app's own sandbox tenant.
 */
@Controller
class ChatController {

    /** Anyone can reach this page, so it must not use up the TMS, database or model allowance. */
    private static final int STARTS_PER_HOUR = 90;
    private static final int MESSAGES_PER_CHAT = 40;
    private static final String TOKEN = "X-Chat-Token";

    record Start(@Pattern(regexp = "CUSTOMER_NOT_REACHABLE|ADDRESS_ISSUE|COD_NOT_READY|CUSTOMER_REFUSED|"
            + "FUTURE_DELIVERY_REQUESTED") String reason, @Pattern(regexp = "en|hi|ta") String language) {
    }

    record Text(String text) {
    }

    record Line(String from, String text, String at) {
    }

    record Chat(UUID id, String token, String awb, List<Line> messages, List<String> writes,
                List<DemoTimeline.Entry> steps, boolean withDesk, boolean optedOut) {
    }

    private record State(String awb, boolean takenOver, boolean optedOut) {
    }

    private final ConversationService conversations;
    private final TmsClient tms;
    private final JdbcClient db;
    private final String apiKey;
    private final KeyVault vault;
    private final Deque<Instant> starts = new ArrayDeque<>();

    private final DemoTimeline timeline;

    ChatController(ConversationService conversations, TmsClient tms, JdbcClient db, DemoTimeline timeline,
                   KeyVault vault, @Value("${app.tms.demo-api-key}") String apiKey) {
        this.timeline = timeline;
        this.vault = vault;
        this.conversations = conversations;
        this.tms = tms;
        this.db = db;
        this.apiKey = apiKey.strip();
    }

    @PostMapping("/chat/api/start")
    @ResponseBody
    Chat start(@Valid @RequestBody Start request) {
        if (apiKey.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The demo chat is not configured");
        }
        return limited(() -> {
            allowStart(Instant.now());
            String awb = tms.sandboxNdr(apiKey, request.reason(), request.language(),
                    Instant.now().plus(Duration.ofSeconds(20)));
            var started = conversations.start(apiKey, awb, "WEB")
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The sandbox gave no NDR"));
            return chat(started.conversationId());
        });
    }

    @PostMapping("/chat/api/{id}/messages")
    @ResponseBody
    Chat say(@PathVariable UUID id, @RequestHeader(name = TOKEN, defaultValue = "") String token,
             @RequestBody Text message) {
        read(id, token); // 404 unless this browser started it
        return limited(() -> answer(id, message));
    }

    private Chat answer(UUID id, Text message) {
        int sent = db.sql("SELECT count(*) FROM messages WHERE conversation_id = ? AND direction = 'IN'")
                .param(id).query(Integer.class).single();
        if (sent >= MESSAGES_PER_CHAT) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Start a new demo chat");
        }
        conversations.handle(id, message.text() == null ? "" : message.text());
        return chat(id);
    }

    /** The id alone is not enough: the ops console shows it, and this reply is not masked. */
    @GetMapping("/chat/api/{id}")
    @ResponseBody
    Chat read(@PathVariable UUID id, @RequestHeader(name = TOKEN, defaultValue = "") String token) {
        if (!MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                vault.sign(id.toString()).getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such demo chat");
        }
        return chat(id);
    }

    private <T> T limited(Supplier<T> work) {
        if (!conversations.pageRequests.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Busy, try again");
        }
        try {
            return work.get();
        } finally {
            conversations.pageRequests.release();
        }
    }

    private Chat chat(UUID id) {
        State state = db.sql("SELECT awb, taken_over, opted_out FROM conversations WHERE id = ? AND source = 'WEB'")
                .param(id)
                .query(State.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such demo chat"));
        List<Line> messages = db.sql("SELECT CASE WHEN direction = 'IN' THEN 'you' WHEN by_ops THEN 'desk' "
                        + "ELSE 'agent' END AS \"from\", body AS text, to_char(at AT TIME ZONE 'Asia/Kolkata', 'HH24:MI') AS at "
                        + "FROM messages WHERE conversation_id = ? "
                        + "ORDER BY id")
                .param(id)
                .query(Line.class)
                .list();
        List<String> writes = db.sql("SELECT kind || ' ' || status FROM decisions WHERE conversation_id = ? "
                        + "ORDER BY created_at")
                .param(id)
                .query(String.class)
                .list();
        return new Chat(id, vault.sign(id.toString()), state.awb(), messages, writes, timeline.of(id),
                state.takenOver(), state.optedOut());
    }

    /** A TMS that is busy or down is a temporary problem, said plainly. */
    @ExceptionHandler(TmsException.class)
    ResponseEntity<Void> tmsFailed() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    private synchronized void allowStart(Instant now) {
        while (!starts.isEmpty() && starts.peekFirst().isBefore(now.minus(Duration.ofHours(1)))) {
            starts.pollFirst();
        }
        if (starts.size() >= STARTS_PER_HOUR) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many demo chats, try again later");
        }
        starts.addLast(now);
    }
}
