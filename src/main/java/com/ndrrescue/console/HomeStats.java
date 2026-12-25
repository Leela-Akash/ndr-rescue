package com.ndrrescue.console;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * A few counts for the public home page: numbers only, nothing about any one customer. The database is
 * asked at most once in 15 minutes and only when someone opens the page, so that Neon can sleep.
 */
@RestController
class HomeStats {

    private static final Logger log = LoggerFactory.getLogger(HomeStats.class);
    private static final Duration KEEP = Duration.ofMinutes(15);
    private static final DateTimeFormatter IST = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)
            .withZone(ZoneId.of("Asia/Kolkata"));

    record Counts(int contacted, int rescued, int resolved, Double medianMinutes, String asOf) {
    }

    private final ConsoleQueries queries;
    private Counts counts;
    private Instant readAt = Instant.EPOCH;

    HomeStats(ConsoleQueries queries) {
        this.queries = queries;
    }

    @GetMapping("/stats")
    synchronized Counts stats() {
        Instant now = Instant.now();
        if (counts == null || now.isAfter(readAt.plus(KEEP))) {
            try {
                var metrics = queries.metrics("");
                counts = new Counts(metrics.contacted(), metrics.rescued(), metrics.resolved(),
                        metrics.minutesToResolve(), IST.format(now));
                readAt = now;
            } catch (RuntimeException e) {
                log.warn("Home page counts not read: {}", e.getClass().getSimpleName());
                if (counts == null) {
                    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
                }
            }
        }
        return counts;
    }
}
