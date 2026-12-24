package com.ndrrescue.feed;

import com.fasterxml.jackson.databind.JsonNode;
import com.ndrrescue.chat.ConversationService;
import com.ndrrescue.tms.TmsClient;
import com.ndrrescue.write.KeyVault;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashSet;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Contacts customers whose delivery has just failed. The sandbox adds new NDRs at the end of the
 * list, so only the last page is read. The database is touched only when there is something new.
 */
@Component
public class FeedPoller {

    private static final Logger log = LoggerFactory.getLogger(FeedPoller.class);
    private static final int PER_PAGE = 50;
    private static final int MAX_PER_ROUND = 5;
    /** The brief wants contact within 30 minutes; older failures belong to the desk's backlog. */
    private static final Duration FRESH = Duration.ofMinutes(60);

    private final TmsClient tms;
    private final ConversationService conversations;
    private final KeyVault vault;
    private final JdbcClient db;
    private final String apiKey;
    /** Leaves the demo page time to open its own chat for the delivery it has just created. */
    private final Duration settle;
    private int lastPage = 1;
    private final Set<String> seen = new LinkedHashSet<>();

    FeedPoller(TmsClient tms, ConversationService conversations, KeyVault vault, JdbcClient db,
               @Value("${app.tms.demo-api-key}") String apiKey,
               @Value("${app.feed.settle-seconds:60}") long settleSeconds) {
        this.tms = tms;
        this.conversations = conversations;
        this.vault = vault;
        this.db = db;
        this.apiKey = apiKey.strip();
        this.settle = Duration.ofSeconds(settleSeconds);
    }

    @Scheduled(fixedDelayString = "${app.feed.every-ms:300000}", initialDelayString = "${app.feed.every-ms:300000}")
    void tick() {
        try {
            poll();
        } catch (RuntimeException e) {
            log.warn("Feed poll failed, trying again next round: {}", e.getClass().getSimpleName());
        }
    }

    /** As after a restart. */
    public synchronized void forget() {
        seen.clear();
    }

    public void poll() {
        TmsClient.inBackground(this::contactNew);
    }

    private synchronized void contactNew() {
        if (apiKey.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        Instant deadline = now.plus(Duration.ofSeconds(25));
        // Usually one call: the page read last time, which also says whether there are more pages now.
        int number = lastPage;
        JsonNode page = tms.ndrPage(apiKey, number, PER_PAGE, deadline);
        int newest = Math.max(1, (page.path("total").asInt() + PER_PAGE - 1) / PER_PAGE);
        int started = 0;
        int unfinished = 0; // the first page that still has someone to contact
        while (true) {
            for (JsonNode ndr : page.path("data")) {
                String awb = ndr.path("awb").asText();
                Instant attempted = time(ndr.path("attempted_at").asText());
                if (attempted == null || attempted.isBefore(now.minus(FRESH)) || seen.contains(awb)) {
                    continue;
                }
                if (attempted.isAfter(now.minus(settle)) || started >= MAX_PER_ROUND) {
                    unfinished = unfinished == 0 ? number : unfinished;
                    continue;
                }
                if (!known(awb)) {
                    conversations.start(apiKey, awb, "FEED");
                    started++;
                }
                seen.add(awb);
            }
            if (number >= newest) {
                break;
            }
            // The list grew. After a long gap only the last pages can still hold fresh failures.
            number = Math.max(number + 1, newest - 1);
            page = tms.ndrPage(apiKey, number, PER_PAGE, deadline);
        }
        // Moved on only now, so a failed read or a full round is picked up again next time.
        lastPage = unfinished == 0 ? newest : unfinished;
        while (seen.size() > 1_000) {
            seen.remove(seen.iterator().next());
        }
        if (started > 0) {
            log.info("Feed: contacted {} new failed deliveries", started);
        }
    }

    private boolean known(String awb) {
        return db.sql("SELECT count(*) FROM conversations WHERE key_hash = ? AND awb = ?")
                .params(vault.hash(apiKey), awb)
                .query(Integer.class)
                .single() > 0;
    }

    private static Instant time(String text) {
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
