package com.ndrrescue.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pulls house, landmark and pincode out of a message, in Java only: addresses never go to a model. */
final class AddressReader {

    /**
     * line1, landmark and pincode are null when not found. rest is what is left of the message,
     * so that "2nd Cross" is never read as a date.
     */
    record Address(boolean present, String line1, String landmark, String pincode, boolean badPincode, String rest) {
    }

    private static final int CI = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final Pattern PINCODE = Pattern.compile("(?<!\\d)\\d{6}(?!\\d)");
    private static final Pattern WRONG_PINCODE = Pattern.compile("(?<!\\d)(\\d{5}|\\d{7})(?!\\d)");
    private static final Pattern PIN_WORD = Pattern.compile("\\bpin ?(code)?\\b|पिन|பின் ?கோடு", CI);
    private static final Pattern PINCODE_PHRASE = Pattern.compile(
            "(\\b(and )?(pin ?code|pin)\\b|पिन ?कोड|பின் ?கோடு)?\\s*(is |:|-)?\\s*(?<!\\d)\\d{5,7}(?!\\d)", CI);
    private static final Pattern HOUSE = Pattern.compile(
            "(?<![\\p{L}\\d])(flat|house|plot|door|shop|villa|room|h\\.? ?no\\.?|मकान)\\s*(no\\.?|number|#)?\\s*[a-z]?-?\\d",
            CI);
    private static final Pattern HOUSE_START = Pattern.compile(
            "(?<![\\p{L}\\d])((flat|house|plot|door|shop|villa|room|block|h\\.? ?no|मकान)(?![\\p{L}])|[a-z]-?\\d|#?\\d)", CI);
    private static final Pattern ADDRESS_CHANGE = Pattern.compile(
            "(address|पता|முகவரி).*(wrong|change|new|missing|update|correct|galat|badal|गलत|बदल|தவறு|மாற்ற)"
                    + "|(wrong|new|change|update|correct|galat) .{0,20}(address|पता)", CI);
    private static final Pattern LEAD_IN = Pattern.compile(
            "^.*(address is|address:|new address|full address|पता है|पता:|முகவரி:)\\s*:?", CI | Pattern.DOTALL);
    private static final Pattern COMPLAINT = Pattern.compile(
            "wrong|missing|galat|गलत|தவறு|change|update|not correct|sorry|moved", CI);
    private static final List<Pattern> LANDMARKS = List.of(
            Pattern.compile("\\b(?:landmark(?: is)?:?|near(?: to)?|opposite|opp\\.?|behind|beside|next to)\\s+([^,.;।\\n]+)", CI),
            Pattern.compile("([^,.;।\\n]+?)\\s+(?:ke paas|ke pass|ke samne|के पास|के सामने|அருகில்|அருகே)", CI));
    private static final Pattern NOT_ADDRESS = Pattern.compile(
            "\\b(deliver|delivery|come|send|tomorrow|today|tmrw|morning|afternoon|evening|please|pay|kal|parso|aaj|subah|"
                    + "dopahar|shaam)\\b|कल|परसों|आज|सुबह|दोपहर|शाम|நாளை|இன்று|காலை|மதியம்|மாலை", CI);

    private AddressReader() {
    }

    static Address read(String text) {
        String pincode = last(PINCODE, text);
        boolean addressWords = HOUSE.matcher(text).find() || ADDRESS_CHANGE.matcher(text).find();
        // "Order 12345" is not a wrong pincode: it needs a pin word or other address text beside it.
        boolean badPincode = pincode == null && WRONG_PINCODE.matcher(text).find()
                && (addressWords || PIN_WORD.matcher(text).find());
        boolean present = pincode != null || badPincode || addressWords;

        String remaining = LEAD_IN.matcher(text).replaceFirst("");
        String lead = text.substring(0, text.length() - remaining.length());
        remaining = PINCODE_PHRASE.matcher(remaining).replaceAll(" ");
        String landmark = null;
        for (Pattern pattern : LANDMARKS) {
            Matcher match = pattern.matcher(remaining);
            if (match.find()) {
                landmark = tidy(match.group(1));
                remaining = remaining.substring(0, match.start()) + "," + remaining.substring(match.end());
                break;
            }
        }

        List<String> rest = new ArrayList<>(List.of(lead));
        String line1 = null;
        Matcher start = HOUSE_START.matcher(remaining);
        if (start.find()) {
            String before = remaining.substring(0, start.start());
            rest.add(before);
            List<String> parts = new ArrayList<>();
            for (String part : remaining.substring(start.start()).split("[,;\\n।]|\\.\\s")) {
                if (NOT_ADDRESS.matcher(part).find() || COMPLAINT.matcher(part).find()) {
                    rest.add(part);
                } else {
                    // "... 560038 hai": the closing "is" is not part of the street.
                    String clean = tidy(tidy(part).replaceAll("(?i)(^|\\s)(hai|he|है)$", ""));
                    if (!clean.isEmpty()) {
                        parts.add(clean);
                    }
                }
            }
            String joined = String.join(", ", parts);
            // A house or building number is required.
            line1 = joined.matches("(?s).*\\d.*") && joined.length() <= 200 ? joined : null;
        } else {
            rest.add(remaining);
        }
        return new Address(present, line1, landmark, pincode, badPincode, String.join(". ", rest));
    }

    /** True if the text has a house word or says the address changes, not just some number. */
    static boolean namesHouse(String text) {
        return HOUSE.matcher(text).find() || ADDRESS_CHANGE.matcher(text).find();
    }

    /** True for 5 or 7 digits, which is a mistyped pincode when a pincode is what we asked for. */
    static boolean wrongLength(String text) {
        return WRONG_PINCODE.matcher(text).find();
    }

    /** A bare answer to "which landmark?". */
    static String tidy(String part) {
        return part.strip().replaceAll("^[\\s,.:;\\-]+|[\\s,.:;\\-।]+$", "").replaceAll("\\s+", " ");
    }

    private static String last(Pattern pattern, String text) {
        Matcher match = pattern.matcher(text);
        String found = null;
        while (match.find()) {
            found = match.group();
        }
        return found;
    }
}
