package com.ndrrescue.console;

import com.ndrrescue.chat.ConversationService;
import com.ndrrescue.llm.Masker;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

/** The ops desk: see every chat, step into one, and check the numbers. Plain server-rendered pages. */
@Controller
@RequestMapping("/console")
class ConsoleController {

    private final ConsoleQueries queries;
    private final ConversationService conversations;

    private final boolean modelKey;
    private final Costs costs;

    ConsoleController(ConsoleQueries queries, ConversationService conversations,
                      @Value("${app.groq.api-key}") String groqKey, Costs costs) {
        this.costs = costs;
        this.queries = queries;
        this.conversations = conversations;
        this.modelKey = !groqKey.isBlank();
    }

    @GetMapping
    String list(@RequestParam(defaultValue = "") String status, @RequestParam(defaultValue = "") String reason,
                @RequestParam(defaultValue = "") String lang, Model model) {
        model.addAttribute("rows", queries.list(status, reason, lang));
        var metrics = queries.metrics();
        model.addAttribute("metrics", metrics);
        model.addAttribute("cost", costs.estimate(metrics.rescued()));
        model.addAttribute("status", status);
        model.addAttribute("reason", reason);
        model.addAttribute("lang", lang);
        model.addAttribute("modelKey", modelKey);
        model.addAttribute("modelProblems", queries.modelProblems());
        return "list";
    }

    @GetMapping("/chats/{id}")
    String chat(@PathVariable UUID id, @RequestAttribute boolean demo, Model model) {
        var chat = queries.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        model.addAttribute("chat", chat);
        model.addAttribute("demo", demo);
        model.addAttribute("canAct", !demo || chat.source().equals("WEB"));
        model.addAttribute("messages", demo ? masked(queries.messages(id)) : queries.messages(id));
        model.addAttribute("events", queries.events(id));
        model.addAttribute("takenOver", conversations.takenOver(id));
        return "chat";
    }

    @PostMapping("/chats/{id}/takeover")
    String takeover(@PathVariable UUID id, @RequestParam boolean on, @RequestAttribute boolean demo) {
        allow(id, demo);
        conversations.takeOver(id, on);
        return back(id);
    }

    @PostMapping("/chats/{id}/reply")
    String reply(@PathVariable UUID id, @RequestParam String text, @RequestAttribute boolean demo) {
        allow(id, demo);
        conversations.opsReply(id, text);
        return back(id);
    }

    /** Stands in for the customer's chat app, which the sandbox does not have. */
    @PostMapping("/chats/{id}/customer")
    String customer(@PathVariable UUID id, @RequestParam String text, @RequestAttribute boolean demo) {
        allow(id, demo);
        // Public demo login: the same limit on requests in progress as the chat page.
        if (!conversations.pageRequests.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Busy, try again");
        }
        try {
            conversations.handle(id, text);
        } finally {
            conversations.pageRequests.release();
        }
        return back(id);
    }

    /** The demo password is public, so it must never be able to silence a chat that is being graded. */
    private void allow(UUID id, boolean demo) {
        if (demo && !queries.find(id).map(chat -> chat.source().equals("WEB")).orElse(false)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "The demo login can act on web demo chats only");
        }
    }

    /** Hides addresses and numbers, including the answer to a question about an address. */
    private static List<ConsoleQueries.Line> masked(List<ConsoleQueries.Line> lines) {
        List<ConsoleQueries.Line> shown = new ArrayList<>();
        boolean addressAsked = false;
        for (ConsoleQueries.Line line : lines) {
            boolean in = line.direction().equals("IN");
            boolean hide = Masker.looksLikeAddress(line.body()) || (in && addressAsked);
            if (!in) {
                addressAsked = hide;
            }
            shown.add(new ConsoleQueries.Line(line.direction(), hide ? "[address hidden]" : Masker.mask(line.body()),
                    line.byOps(), line.at()));
        }
        return shown;
    }

    private static String back(UUID id) {
        return "redirect:/console/chats/" + id;
    }
}
