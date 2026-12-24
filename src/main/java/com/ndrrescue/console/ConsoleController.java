package com.ndrrescue.console;

import com.ndrrescue.chat.ConversationService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

/** The ops desk: see every chat, step into one, and check the numbers. Plain server-rendered pages. */
@Controller
@RequestMapping("/console")
class ConsoleController {

    private final ConsoleQueries queries;
    private final ConversationService conversations;

    ConsoleController(ConsoleQueries queries, ConversationService conversations) {
        this.queries = queries;
        this.conversations = conversations;
    }

    @GetMapping
    String list(@RequestParam(defaultValue = "") String status, @RequestParam(defaultValue = "") String reason,
                @RequestParam(defaultValue = "") String lang, Model model) {
        model.addAttribute("rows", queries.list(status, reason, lang));
        model.addAttribute("metrics", queries.metrics());
        model.addAttribute("status", status);
        model.addAttribute("reason", reason);
        model.addAttribute("lang", lang);
        return "list";
    }

    @GetMapping("/chats/{id}")
    String chat(@PathVariable UUID id, Model model) {
        var chat = queries.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        model.addAttribute("chat", chat);
        model.addAttribute("messages", queries.messages(id));
        model.addAttribute("events", queries.events(id));
        model.addAttribute("takenOver", conversations.takenOver(id));
        return "chat";
    }

    @PostMapping("/chats/{id}/takeover")
    String takeover(@PathVariable UUID id, @RequestParam boolean on) {
        conversations.takeOver(id, on);
        return back(id);
    }

    @PostMapping("/chats/{id}/reply")
    String reply(@PathVariable UUID id, @RequestParam String text) {
        conversations.opsReply(id, text);
        return back(id);
    }

    /** Stands in for the customer's chat app, which the sandbox does not have. */
    @PostMapping("/chats/{id}/customer")
    String customer(@PathVariable UUID id, @RequestParam String text) {
        conversations.handle(id, text);
        return back(id);
    }

    private static String back(UUID id) {
        return "redirect:/console/chats/" + id;
    }
}
