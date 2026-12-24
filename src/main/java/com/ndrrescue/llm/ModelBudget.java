package com.ndrrescue.llm;

import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The free tier is small, so one chat or one TMS key cannot use it all. Kept in memory: a restart
 * resets the counts, which only costs some quota.
 */
@Component
public class ModelBudget {

    private static final int PER_CHAT = 5;
    private static final int PER_KEY = 60;
    private static final int MAX_ENTRIES = 5_000;

    private final Clock clock;
    private final Map<Object, Integer> used = new HashMap<>();
    private LocalDate day;

    ModelBudget(Clock clock) {
        this.clock = clock;
    }

    /** Counts one model call, or returns false if this chat or key has had its share today. */
    public synchronized boolean take(UUID chat, String keyHash) {
        LocalDate today = LocalDate.now(clock);
        if (!today.equals(day) || used.size() > MAX_ENTRIES) {
            used.clear();
            day = today;
        }
        if (used.getOrDefault(chat, 0) >= PER_CHAT || used.getOrDefault(keyHash, 0) >= PER_KEY) {
            return false;
        }
        used.merge(chat, 1, Integer::sum);
        used.merge(keyHash, 1, Integer::sum);
        return true;
    }
}
