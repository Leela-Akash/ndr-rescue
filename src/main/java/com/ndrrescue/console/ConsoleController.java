package com.ndrrescue.console;

import com.ndrrescue.chat.ConversationService;
import com.ndrrescue.chat.Screen;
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
                @RequestParam(defaultValue = "") String lang, @RequestParam(defaultValue = "") String source,
                @RequestParam(defaultValue = "") String q, @RequestAttribute boolean demo, Model model) {
        String search = q.strip().length() > 40 ? q.strip().substring(0, 40) : q.strip();
        model.addAttribute("rows", queries.list(status, reason, lang, source, search));
        model.addAttribute("seen", queries.now());
        var queue = queries.queue();
        model.addAttribute("queue", queue);
        model.addAttribute("waiting", queue.stream().filter(chat -> chat.status().equals("NEEDS_HUMAN"))
                .mapToInt(ConsoleQueries.Waiting::total).findFirst().orElse(0));
        var metrics = queries.metrics(source);
        model.addAttribute("metrics", metrics);
        // The cost is of everything sent, so it is divided by every rescue, whatever the filter.
        model.addAttribute("cost", costs.estimate(queries.metrics("").rescued()));
        model.addAttribute("status", status);
        model.addAttribute("reason", reason);
        model.addAttribute("lang", lang);
        model.addAttribute("source", source);
        model.addAttribute("q", search);
        model.addAttribute("demo", demo);
        model.addAttribute("modelKey", modelKey);
        model.addAttribute("modelProblems", queries.modelProblems());
        return "list";
    }

    @GetMapping("/chats/{id}")
    String chat(@PathVariable UUID id, @RequestAttribute boolean demo, Model model) {
        model.addAttribute("seen", queries.now());
        var chat = queries.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        model.addAttribute("chat", chat);
        model.addAttribute("demo", demo);
        model.addAttribute("canAct", !demo || chat.source().equals("WEB"));
        model.addAttribute("messages", demo ? masked(queries.messages(id), chat) : queries.messages(id));
        model.addAttribute("steps", Timeline.of(queries.events(id)));
        model.addAttribute("takenOver", conversations.takenOver(id));
        model.addAttribute("closed", queries.closed(id));
        return "chat";
    }

    @PostMapping("/chats/{id}/handled")
    String handled(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean list,
                   @RequestParam(defaultValue = "0") long seen, @RequestAttribute boolean demo) {
        allow(id, demo);
        queries.markHandled(id, seen);
        return list ? "redirect:/console" : back(id);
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

    /**
     * Hides addresses and numbers. A word list cannot know every landmark, so once an address has come up
     * (from the start on an address problem) a customer's message is shown, for the rest of the chat, only
     * if its words could not name a place.
     */
    private static List<ConsoleQueries.Line> masked(List<ConsoleQueries.Line> lines, ConsoleQueries.Row chat) {
        List<ConsoleQueries.Line> shown = new ArrayList<>();
        boolean collecting = "ADDRESS_ISSUE".equals(chat.reasonCode());
        for (ConsoleQueries.Line line : lines) {
            String body = line.body();
            boolean address = Masker.looksLikeAddress(body) || Screen.givesAddress(body);
            boolean hide;
            if (line.direction().equals("IN")) {
                hide = address || (collecting && !Screen.cannotNameAPlace(body) && !Screen.publishedButton(body));
                collecting |= address;
            } else if (line.byOps()) {
                // The demo desk types only into demo chats; elsewhere a person may repeat a real address,
                // or ask for one in any words, so what follows is hidden too.
                boolean elsewhere = !chat.source().equals("WEB");
                hide = address || (collecting && elsewhere);
                collecting |= address || elsewhere || Screen.asksForAddress(body);
            } else {
                // Our own replies are fixed text. Only the one that reads the address back carries it.
                hide = Screen.readsAddressBack(body);
                collecting |= hide || Screen.asksForAddress(body);
            }
            String text = !hide ? Masker.mask(body)
                    : Screen.readsAddressBack(body) && line.direction().equals("OUT") && !line.byOps()
                    ? Masker.mask(Screen.withoutTheAddress(body)) : "[address hidden]";
            shown.add(new ConsoleQueries.Line(line.direction(), text,
                    line.byOps(), line.at()));
        }
        return shown;
    }

    private static String back(UUID id) {
        return "redirect:/console/chats/" + id;
    }
}
