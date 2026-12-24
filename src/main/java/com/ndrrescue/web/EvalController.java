package com.ndrrescue.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ndrrescue.chat.ConversationService;
import com.ndrrescue.tms.TmsException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The two endpoints the graders call. Paths and field names are fixed by the brief. */
@RestController
@RequestMapping("/api/eval/conversations")
@ConditionalOnProperty(name = "app.eval-enabled", havingValue = "true")
class EvalController {

    record StartRequest(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,40}") String awb,
            @JsonProperty("tms_api_key") @NotBlank @Pattern(regexp = "[\\x21-\\x7E]{1,200}") String tmsApiKey) {
    }

    /** Any text is accepted, also none: the customer gets an answer, never a validation error. */
    record MessageRequest(String text) {
    }

    record Message(String text) {
    }

    record StartResponse(@JsonProperty("conversation_id") UUID conversationId, List<Message> messages) {
    }

    record MessagesResponse(List<Message> messages) {
    }

    private static final Logger log = LoggerFactory.getLogger(EvalController.class);

    private final ConversationService conversations;
    /** A request can wait on the TMS for seconds. Keep 4 of the 16 threads free for /health. */
    private final Semaphore busy = new Semaphore(12);

    EvalController(ConversationService conversations) {
        this.conversations = conversations;
    }

    private static <T> T timed(String what, Supplier<T> work) {
        long from = System.nanoTime();
        try {
            return work.get();
        } finally {
            log.info("timing request {} took {} ms", what, (System.nanoTime() - from) / 1_000_000);
        }
    }

    private <T> T limited(Supplier<T> work) {
        if (!busy.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Busy, try again");
        }
        try {
            return work.get();
        } finally {
            busy.release();
        }
    }

    @PostMapping
    StartResponse start(@Valid @RequestBody StartRequest request) {
        var started = timed("start", () -> limited(() -> conversations.start(request.tmsApiKey(), request.awb())))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No NDR for this AWB"));
        return new StartResponse(started.conversationId(), wrap(started.messages()));
    }

    @PostMapping("/{id}/messages")
    MessagesResponse message(@PathVariable UUID id, @RequestBody MessageRequest request) {
        if (!busy.tryAcquire()) {
            // A customer message always gets a 200.
            return new MessagesResponse(wrap(List.of("I am very busy right now. Please send that again in a minute.")));
        }
        try {
            return timed("message", () -> conversations.handle(id, request.text() == null ? "" : request.text()))
                    .map(replies -> new MessagesResponse(wrap(replies)))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such conversation"));
        } finally {
            busy.release();
        }
    }

    /** Passes on a bad key or AWB; anything else is a temporary TMS problem. */
    @ExceptionHandler(TmsException.class)
    ResponseEntity<Void> tmsFailed(TmsException e) {
        boolean callerError = e.status() == 401 || e.status() == 404;
        return ResponseEntity.status(callerError ? e.status() : 503).build();
    }

    private static List<Message> wrap(List<String> texts) {
        return texts.stream().map(Message::new).toList();
    }
}
