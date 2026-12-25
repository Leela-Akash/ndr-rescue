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
            "(?<![\\p{L}\\d])(flat|house|plot|door|shop|villa|room|h\\.? ?no\\.?|मकान|फ्लैट|प्लॉट|घर|दुकान|कमरा|ब्लॉक"
                    + "|எண்|பிளாட்|ப்ளாட்)\\s*(no\\.?|number|#|नं\\.?|नंबर|संख्या|எண்)?\\s*[:#]?\\s*[a-z]?-?\\d",
            CI);
    private static final Pattern HOUSE_START = Pattern.compile(
            "(?<![\\p{L}\\d])((flat|house|plot|door|shop|villa|room|block|h\\.? ?no|मकान|फ्लैट|प्लॉट|घर|दुकान|कमरा|ब्लॉक"
                    + "|(?:வீட்டு |கதவு )?எண்|பிளாட்|ப்ளாட்)(?![\\p{L}\\p{M}])|[a-z]-?\\d|#?\\d)", CI);
    /** Words that introduce an address and are not part of it. */
    private static final Pattern LABEL_WORD = Pattern.compile(
            "address|\\b(to|is|at|my|the)\\b|पता|முகவரி|அட்ரஸ்", CI);
    private static final Pattern ADDRESS_CHANGE = Pattern.compile(
            "(address|पता|முகவரி|அட்ரஸ்).*(wrong|change|new|missing|update|correct|galat|badal|गलत|बदल|தவறு|மாற்ற|மாத்த)"
                    + "|(wrong|new|change|update|correct|galat|naya|nayi|नया|नई|புதிய) .{0,20}(address|पता|முகவரி|அட்ரஸ்)", CI);
    private static final Pattern LEAD_IN = Pattern.compile(
            "^.*(address is|address:|new address|full address|पता है|पता:|முகவரி:)\\s*:?", CI | Pattern.DOTALL);
    private static final Pattern COMPLAINT = Pattern.compile(
            "wrong|missing|galat|गलत|தவறு|change|update|not correct|sorry|moved", CI);
    private static final List<Pattern> LANDMARKS = List.of(
            // "near" is dropped; "opposite" or "behind" is kept, or the courier looks on the wrong side.
            Pattern.compile("\\b(?:land ?ma?rk(?: is)?:?|near(?: to)?)\\s+(?:near\\s+)?([^,.;।\\n]+)"
                    + "|\\b((?:opposite|opp\\.?|behind|beside|next to)\\s+[^,.;।\\n]+)", CI),
            Pattern.compile("([^,.;।\\n]+?)\\s+(?:ke paas|ke pass|के पास|के नज़दीक|के करीब|அருகில்|அருகே|பக்கத்தில்|(?:பக்கத்துல|அருகில)(?![\\p{L}\\p{M}]))"
                    + "|([^,.;।\\n]+?\\s+(?:ke samne|ke saamne|ke peeche|ke piche|ke bagal(?: mein| me)?"
                    + "|के सामने|के पीछे|के बगल में|எதிரில்|எதிரே|பின்னால்|பின்புறம்|(?:எதிர்ல|எதிரில)(?![\\p{L}\\p{M}])))", CI));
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
                landmark = tidy(match.group(1) != null ? match.group(1) : match.group(2));
                remaining = remaining.substring(0, match.start()) + "," + remaining.substring(match.end());
                break;
            }
        }

        List<String> rest = new ArrayList<>(List.of(lead));
        String line1 = null;
        Matcher start = HOUSE_START.matcher(remaining);
        if (start.find()) {
            // A house word marks the start itself; a bare number may have a name before it.
            int from = start.group().matches("(?s)([A-Za-z]-?\\d|#?\\d).*") ? lineStart(remaining, start.start()) : start.start();
            rest.add(remaining.substring(0, from));
            List<String> parts = new ArrayList<>();
            for (String part : remaining.substring(from).split("[,;\\n।]|\\.\\s")) {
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

    /**
     * An unknown word before the number ("Gali 4", "Wing 2") belongs to the address. It is kept unless
     * it reads like the sentence around the address.
     */
    private static int lineStart(String text, int match) {
        int from = match;
        while (from > 0 && ",;\n।.:?!".indexOf(text.charAt(from - 1)) < 0) {
            from--;
        }
        String before = text.substring(from, match).strip();
        boolean partOfIt = !before.isEmpty() && before.split("\\s+").length <= 3 && !NOT_ADDRESS.matcher(before).find()
                && !COMPLAINT.matcher(before).find() && !LABEL_WORD.matcher(before).find();
        return partOfIt ? from : match;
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
