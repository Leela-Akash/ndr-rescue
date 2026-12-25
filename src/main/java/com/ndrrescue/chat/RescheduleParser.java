package com.ndrrescue.chat;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a delivery day and slot from a message in English, Hinglish, Hindi or Tamil.
 * It only reports what was said; whether that day is allowed is decided by the caller.
 */
public final class RescheduleParser {

    /** The refused sets hold days and slots the customer ruled out ("not tomorrow"). */
    public record Parsed(LocalDate date, String slot, boolean ambiguous,
                         Set<LocalDate> refusedDates, Set<String> refusedSlots) {
    }

    // Indic words have no \b: vowel signs break it. NOT_INSIDE stops a match inside a longer word.
    private static final String END = "(?![\\p{L}\\p{M}])";
    private static final String START = "(?<![\\p{L}\\p{M}])";

    private static final Pattern CLAUSES =
            Pattern.compile("[.!?;,\n।]|\\bbut\\b|\\binstead\\b|\\blekin\\b|\\bisliye\\b|लेकिन|इसलिए|ஆனால்");
    private static final Pattern NEGATION = Pattern.compile(
            "\\b(not|no|don'?t|can'?t|cannot|won'?t|never|nahi|nahin|mat)\\b|नहीं|" + START + "मत" + END
                    + "|இல்லை|வேண்டாம்|முடியாது|மாட்டேன்"
                    // Saying when they are away is not asking for that day.
                    + "|\\b(out of (station|town)|busy|away|travell?ing|bahar)\\b|बाहर|வெளியூர்|வெளியே");
    private static final Pattern DAY_AFTER = Pattern.compile(
            "\\bday after (tomorrow|tmrw)\\b|\\bparson?\\b|परसों|परसो|நாளை மறு ?நாள்|நாளன்னைக்கு");
    private static final Pattern TOMORROW =
            Pattern.compile("\\b(tomorrow|tmrw|tmr|kal)\\b|" + START + "कल" + END + "|நாளை");
    private static final Pattern TODAY = Pattern.compile("\\b(today|aaj)\\b|" + START + "आज" + END + "|இன்று|இன்னைக்கு");
    private static final Pattern DAY_OF_MONTH = Pattern.compile(
            "\\b([12]?\\d|3[01]) ?(?:(?:st|nd|rd|th)\\b(?!\\s*(floor|cross|main|street|road|lane|stage|phase|block|sector))"
                    + "|tarikh|tareekh|tarik\\b|tareek\\b|तारीख|ஆம் தேதி|தேதி)");
    private static final Map<String, Pattern> SLOTS = Map.of(
            "morning", Pattern.compile("\\b(morning|subah|before noon)\\b|सुबह|காலை"),
            "afternoon", Pattern.compile("\\b(afternoon|dopahar|dopeher)\\b|दोपहर|மதியம்|மத்தியானம்|பிற்பகல்"),
            "evening", Pattern.compile("\\b(evening|shaam|sham)\\b|शाम|மாலை|சாயந்திரம்|சாயங்காலம்"));
    /** Monday first, as in DayOfWeek. */
    private static final List<Pattern> WEEKDAYS = List.of(
            Pattern.compile("\\b(monday|somvaa?r|somwaa?r)\\b|सोमवार|திங்கள்"),
            Pattern.compile("\\b(tuesday|mangalvaa?r|mangalwaa?r)\\b|मंगलवार|செவ்வாய்"),
            Pattern.compile("\\b(wednesday|budhvaa?r|budhwaa?r)\\b|बुधवार|புதன்"),
            Pattern.compile("\\b(thursday|guruvaa?r|guruwaa?r)\\b|गुरुवार|வியாழ"),
            Pattern.compile("\\b(friday|shukravaa?r|shukrawaa?r)\\b|शुक्रवार|வெள்ளி"),
            Pattern.compile("\\b(saturday|shanivaa?r|shaniwaa?r)\\b|शनिवार|சனிக்கிழமை"),
            Pattern.compile("\\b(sunday|ravivaa?r|raviwaa?r|itvaa?r|itwaa?r)\\b|रविवार|इतवार|ஞாயிறு|ஞாயிற்று"));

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
            for (var slot : SLOTS.entrySet()) {
                if (slot.getValue().matcher(clause).find()) {
                    (refused ? refusedSlots : slots).add(slot.getKey());
                }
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
            if (WEEKDAYS.get(day.ordinal()).matcher(rest).find()) {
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
