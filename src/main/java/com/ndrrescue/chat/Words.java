package com.ndrrescue.chat;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * Rewrites short forms and spellings to the words the rules know. A listed form is certain. A word one
 * slip away from a day or slot is only a guess, and the customer is asked before anything is written.
 */
final class Words {

    record Normalised(String text, boolean guessed) {
    }

    /** Letters with their vowel signs, digits and apostrophes: one word in any of the four languages. */
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}']+");

    private static final Map<String, String> KNOWN = Map.ofEntries(
            Map.entry("tmrw", "tomorrow"), Map.entry("tmr", "tomorrow"), Map.entry("tmrrw", "tomorrow"),
            Map.entry("tmro", "tomorrow"), Map.entry("2moro", "tomorrow"), Map.entry("2mrw", "tomorrow"),
            Map.entry("tomm", "tomorrow"),
            Map.entry("tommorow", "tomorrow"), Map.entry("tommorrow", "tomorrow"), Map.entry("tomorow", "tomorrow"),
            Map.entry("evng", "evening"), Map.entry("evg", "evening"), Map.entry("eve", "evening"),
            Map.entry("mrng", "morning"), Map.entry("mrg", "morning"), Map.entry("morng", "morning"),
            Map.entry("aftn", "afternoon"),
            Map.entry("plz", "please"), Map.entry("pls", "please"), Map.entry("ys", "yes"),
            Map.entry("retrun", "return"), Map.entry("retun", "return"),
            Map.entry("kl", "kal"), Map.entry("prso", "parso"), Map.entry("parson", "parso"),
            Map.entry("aj", "aaj"), Map.entry("subh", "subah"), Map.entry("subha", "subah"),
            Map.entry("dopher", "dopahar"), Map.entry("dophar", "dopahar"), Map.entry("dupahar", "dopahar"),
            Map.entry("nhi", "nahi"), Map.entry("wapis", "wapas"), Map.entry("krdo", "kar do"),
            Map.entry("kro", "karo"), Map.entry("bhj", "bhej"),
            Map.entry("साम", "शाम"), Map.entry("सुभे", "सुबह"), Map.entry("நாளக்கி", "நாளை"), Map.entry("सुभह", "सुबह"), Map.entry("सुबे", "सुबह"),
            Map.entry("दोपहेर", "दोपहर"), Map.entry("दुपहर", "दोपहर"),
            Map.entry("நாளைக்கி", "நாளை"), Map.entry("நாளக்கு", "நாளை"), Map.entry("நாளன்னிக்கு", "நாளன்னைக்கு"),
            Map.entry("दोपेहर", "दोपहर"), Map.entry("सवेरे", "सुबह"), Map.entry("savere", "subah"),
            Map.entry("sawere", "subah"), Map.entry("साँझ", "शाम"), Map.entry("सांझ", "शाम"), Map.entry("சாய்ந்தரம்", "மாலை"), Map.entry("சாயந்தரம்", "மாலை"),
            Map.entry("சனிகிழம", "சனிக்கிழமை"), Map.entry("சனிகிழமை", "சனிக்கிழமை"),
            Map.entry("மத்யானம்", "மதியம்"), Map.entry("வேணாம்", "வேண்டாம்"), Map.entry("வேணா", "வேண்டாம்"),
            Map.entry("இல்ல", "இல்லை"));

    private static final List<String> GUESSABLE = List.of("tomorrow", "morning", "afternoon", "evening",
            "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday");

    private Words() {
    }

    static Normalised normalise(String text) {
        AtomicBoolean guessed = new AtomicBoolean();
        String out = WORD.matcher(text).replaceAll(match -> {
            String word = match.group().toLowerCase(Locale.ROOT);
            String known = KNOWN.get(word);
            if (known != null) {
                return known;
            }
            // Short words are too close to each other ("money", "monday") to be worth guessing.
            if (word.length() >= 6 && !GUESSABLE.contains(word)) {
                for (String target : GUESSABLE) {
                    if (oneSlip(word, target)) {
                        guessed.set(true);
                        return target;
                    }
                }
            }
            return match.group();
        });
        return new Normalised(out, guessed.get());
    }

    /** One letter missing, extra or wrong, or two neighbours swapped. */
    private static boolean oneSlip(String a, String b) {
        if (Math.abs(a.length() - b.length()) > 1) {
            return false;
        }
        int i = 0;
        while (i < a.length() && i < b.length() && a.charAt(i) == b.charAt(i)) {
            i++;
        }
        if (a.length() > b.length()) {
            return a.substring(i + 1).equals(b.substring(i));
        }
        if (a.length() < b.length()) {
            return a.substring(i).equals(b.substring(i + 1));
        }
        if (i == a.length()) {
            return false;
        }
        boolean wrongLetter = a.substring(i + 1).equals(b.substring(i + 1));
        boolean swapped = i + 1 < a.length() && a.charAt(i) == b.charAt(i + 1) && a.charAt(i + 1) == b.charAt(i)
                && a.substring(i + 2).equals(b.substring(i + 2));
        return wrongLetter || swapped;
    }
}
