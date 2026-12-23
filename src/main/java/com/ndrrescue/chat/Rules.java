package com.ndrrescue.chat;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** What a message asks for, read with plain patterns. No network and no model. */
final class Rules {

    /** "stop" alone, or stop/no more messages. Not "stop wasting my time", which is only anger. */
    private static final List<Pattern> STOP = patterns(
            "^\\W*(please |pls )?(stop|unsubscribe)( (it|all|now|please|pls))*\\W*$",
            "^\\W*stop\\s*[.!,\\n]",
            "\\b(stop|quit) (messaging|texting|msging|calling|sending|spamming|contacting)\\b",
            "\\b(don'?t|do not|never) (message|msg|text|contact|whatsapp) (me|again)\\b",
            "\\bunsubscribe\\b|\\bopt( me)? ?out\\b|\\bremove my number\\b");

    private Rules() {
    }

    static boolean stop(String text) {
        return any(STOP, normalise(text));
    }

    static String normalise(String text) {
        return text.toLowerCase(Locale.ROOT).replace('’', '\'').strip();
    }

    private static boolean any(List<Pattern> patterns, String text) {
        return patterns.stream().anyMatch(p -> p.matcher(text).find());
    }

    private static List<Pattern> patterns(String... regexes) {
        return java.util.Arrays.stream(regexes).map(Pattern::compile).toList();
    }
}
