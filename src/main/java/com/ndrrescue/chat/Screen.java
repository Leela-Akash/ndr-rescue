package com.ndrrescue.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ndrrescue.llm.Masker;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * What the console needs to know to hide addresses from the public demo login. It only reads: nothing
 * here changes how a message is understood or what is written.
 */
public final class Screen {

    /** The fixed words our own replies start with, taken from the replies themselves so they cannot drift. */
    private static final List<String> ASKS = opening(say -> say.askAddress(List.of()));
    private static final List<String> REFUSED_PINCODE = Stream.concat(opening(Templates::badPincode).stream(),
            Stream.of(Lang.values()).map(lang -> {
                String text = new Templates(lang).notServiceable("#");
                return text.substring(0, text.indexOf('#'));
            })).toList();
    private static final List<String> SAVED = opening(say -> say.addressSaved("", "", ""));

    private static final Set<String> BUTTONS = buttons();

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

    /** One of our replies asking for part of an address, or for another pincode. */
    public static boolean asksForAddress(String reply) {
        return ASKS.stream().anyMatch(reply::contains) || REFUSED_PINCODE.stream().anyMatch(reply::contains);
    }

    /** A message the address reader finds an address in; it knows words the model masker's list does not. */
    public static boolean givesAddress(String message) {
        AddressReader.Address address = AddressReader.read(message);
        return address.present() || address.landmark() != null;
    }

    /** One of our replies reading the saved address back. */
    public static boolean readsAddressBack(String reply) {
        return SAVED.stream().anyMatch(reply::contains);
    }

    /** Our read-back of a saved address, cut after its fixed first words: whatever follows is dropped. */
    public static String withoutTheAddress(String reply) {
        return SAVED.stream()
                .filter(reply::contains)
                .mapToInt(opening -> reply.indexOf(opening) + opening.length())
                .min()
                .stream()
                .mapToObj(end -> reply.substring(0, end) + ": [address hidden]")
                .findFirst()
                .orElse("[address hidden]");
    }

    /** Exactly the words of one of the demo page's example buttons that holds no address. */
    public static boolean publishedButton(String message) {
        return BUTTONS.contains(message);
    }

    private static Set<String> buttons() {
        try (InputStream file = Screen.class.getResourceAsStream("/static/examples.json")) {
            Set<String> words = new HashSet<>();
            new ObjectMapper().readTree(file).forEach(language -> language.forEach(button -> {
                for (String field : new String[] {"text", "saturday"}) {
                    String text = button.path(field).asText();
                    if (!text.isEmpty() && !givesAddress(text) && !Masker.looksLikeAddress(text)) {
                        words.add(text);
                    }
                }
            }));
            return Set.copyOf(words);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Only words that ask for a day or a payment, say yes or no, or say stop: none can name a place. */
    public static boolean cannotNameAPlace(String message) {
        String said = Words.normalise(message).text();
        int words = said.strip().split("\\s+").length;
        return Rules.onlyARequest(said) || (words <= 3 && (Rules.clearYes(said) || Rules.bareNo(said)
                || Rules.stop(message)));
    }
}
