package com.ndrrescue.chat;

import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * What the console needs to know to hide addresses from the public demo login. It only reads: nothing
 * here changes how a message is understood or what is written.
 */
public final class Screen {

    /** The fixed words our own replies start with, taken from the replies themselves so they cannot drift. */
    private static final List<String> ASKS = opening(say -> say.askAddress(List.of()));
    private static final List<String> SAVED = opening(say -> say.addressSaved("", "", ""));

    private Screen() {
    }

    private static List<String> opening(Function<Templates, String> reply) {
        return Stream.of(Lang.values()).map(lang -> {
            String text = reply.apply(new Templates(lang));
            // Up to where the changing part goes: after a colon, or before the final full stop.
            int colon = text.indexOf(':');
            return colon > 0 ? text.substring(0, colon) : text.substring(0, text.length() - 2);
        }).toList();
    }

    /** One of our replies asking for part of an address. */
    public static boolean asksForAddress(String reply) {
        return ASKS.stream().anyMatch(reply::contains);
    }

    /** One of our replies reading the saved address back. */
    public static boolean readsAddressBack(String reply) {
        return SAVED.stream().anyMatch(reply::contains);
    }

    /** Only words that ask for a day or a payment, say yes or no, or say stop: none can name a place. */
    public static boolean cannotNameAPlace(String message) {
        String said = Words.normalise(message).text();
        int words = said.strip().split("\\s+").length;
        return Rules.onlyARequest(said) || (words <= 3 && (Rules.clearYes(said) || Rules.bareNo(said)
                || Rules.stop(message)));
    }
}
