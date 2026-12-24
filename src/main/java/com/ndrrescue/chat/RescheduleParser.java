package com.ndrrescue.chat;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a delivery day and slot from an English message (other languages come in phase B).
 * It only reports what was said; whether that day is allowed is decided by the caller.
 */
public final class RescheduleParser {

    /** The refused sets hold days and slots the customer ruled out ("not tomorrow"). */
    public record Parsed(LocalDate date, String slot, boolean ambiguous,
                         Set<LocalDate> refusedDates, Set<String> refusedSlots) {
    }

    private static final Pattern CLAUSES = Pattern.compile("[.!?;,\n]|\\bbut\\b|\\binstead\\b");
    private static final Pattern NEGATION =
            Pattern.compile("\\b(not|no|don'?t|can'?t|cannot|won'?t|never)\\b");
    private static final Pattern DAY_AFTER = Pattern.compile("\\bday after (tomorrow|tmrw)\\b");
    private static final Pattern TOMORROW = Pattern.compile("\\b(tomorrow|tmrw|tmr)\\b");
    private static final Pattern TODAY = Pattern.compile("\\btoday\\b");
    private static final Pattern DAY_OF_MONTH = Pattern.compile("\\b([12]?\\d|3[01])(st|nd|rd|th)\\b(?!\\s*(floor|cross|main|street|road|lane|stage|phase|block|sector))");
    private static final Pattern SLOT = Pattern.compile("\\b(morning|afternoon|evening)\\b");

    private RescheduleParser() {
    }

    public static Parsed parse(String text, LocalDate today) {
        Set<LocalDate> dates = new LinkedHashSet<>();
        Set<String> slots = new LinkedHashSet<>();
        Set<LocalDate> refusedDates = new LinkedHashSet<>();
        Set<String> refusedSlots = new LinkedHashSet<>();
        for (String clause : CLAUSES.split(text.toLowerCase(Locale.ROOT).replace('’', '\''))) {
            // "don't come tomorrow" or "I was not home today" must never book that day.
            boolean refused = NEGATION.matcher(clause).find();
            readDates(clause, today, refused ? refusedDates : dates);
            Matcher slot = SLOT.matcher(clause);
            while (slot.find()) {
                (refused ? refusedSlots : slots).add(slot.group(1));
            }
        }
        boolean ambiguous = dates.size() > 1 || slots.size() > 1;
        return new Parsed(
                dates.size() == 1 ? dates.iterator().next() : null,
                slots.size() == 1 ? slots.iterator().next() : null,
                ambiguous, refusedDates, refusedSlots);
    }

    private static void readDates(String clause, LocalDate today, Set<LocalDate> dates) {
        // "day after tomorrow" contains "tomorrow", so it is read first and removed.
        Matcher dayAfter = DAY_AFTER.matcher(clause);
        if (dayAfter.find()) {
            dates.add(today.plusDays(2));
        }
        String rest = dayAfter.replaceAll(" ");
        if (TOMORROW.matcher(rest).find()) {
            dates.add(today.plusDays(1));
        }
        if (TODAY.matcher(rest).find()) {
            dates.add(today);
        }
        for (DayOfWeek day : DayOfWeek.values()) {
            if (rest.matches(".*\\b" + day.name().toLowerCase(Locale.ROOT) + "\\b.*")) {
                dates.add(today.plusDays((day.getValue() - today.getDayOfWeek().getValue() + 7) % 7));
            }
        }
        Matcher number = DAY_OF_MONTH.matcher(rest);
        while (number.find()) {
            int day = Integer.parseInt(number.group(1));
            LocalDate month = day >= today.getDayOfMonth() ? today : today.plusMonths(1);
            // "31st" in a 30-day month is unclear: ask, do not book a neighbouring date.
            if (day >= 1 && day <= month.lengthOfMonth()) {
                dates.add(month.withDayOfMonth(day));
            }
        }
    }
}
