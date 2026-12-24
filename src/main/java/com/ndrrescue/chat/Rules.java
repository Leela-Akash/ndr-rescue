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

    private static final List<Pattern> PROMISE = patterns(
            "\\b(discount|refund|cash ?back|free delivery|money back|compensation|coupon)\\b|\\d+ ?% off");

    private static final List<Pattern> PAY = patterns(
            "\\b(pay|paying|payment)\\b.{0,20}\\b(online|now|link|upi|card)\\b",
            "\\b(online|upi|prepaid) (payment|pay)\\b|\\b(upi|payment) link\\b|\\bprepaid\\b",
            "\\bpay (via|by|using|through) (upi|card)\\b");
    private static final List<Pattern> PAY_QUESTION = patterns(
            "\\b(can|could|may) (i|we)\\b|\\bis (it|that) possible\\b|\\bdo you (take|accept)\\b|\\bis .* available\\b");
    private static final List<Pattern> PAY_REFUSED = patterns(
            "\\b(not|no|don'?t|can'?t|cannot|won'?t)\\b.{0,15}\\b(pay online|online|upi|prepaid)\\b");

    /** Words that mean "take it back" whatever else the message says. */
    private static final List<Pattern> RETURN = patterns(
            "\\bcancel\\b|\\breturn (it|this|the|my)\\b|\\bsend (it|this) back\\b|\\btake (it|this) back\\b",
            "\\bnever ordered\\b|\\b(did ?n'?t|did not) order\\b|^\\W*return\\W*$");
    /** "I don't want it" is a return only if the message names no day. */
    private static final List<Pattern> UNWANTED = patterns(
            "\\b(don'?t|do not|no longer) (want|need) (it|this|the|that)\\b|\\bnot interested\\b",
            "\\b(don'?t|do not) (want|need) (it )?any ?more\\b");

    private static final List<Pattern> AFFIRM = patterns(
            "^\\W*(yes|yeah|yep|yup|ok|okay|sure|correct|right|confirm(ed)?|that'?s (right|correct)|go ahead|please do)\\b");
    private static final List<Pattern> DENY = patterns("^\\W*(no|nope|nah)\\b");

    private static final List<Pattern> ANGER = patterns(
            "\\b(useless|stupid|idiot|nonsense|rubbish|shut up|leave me alone|wasting my time|fed up|fraud|scam)\\b");
    private static final List<Pattern> OFF_TOPIC = patterns(
            "\\b(cricket|score|match|weather|joke|movie|song|recipe|recommend|who won|election)\\b");

    private Rules() {
    }

    static boolean promise(String text) {
        return any(PROMISE, normalise(text));
    }

    static boolean pay(String text) {
        String said = normalise(text);
        return any(PAY, said) && !any(PAY_REFUSED, said);
    }

    static boolean payQuestion(String text) {
        return any(PAY_QUESTION, normalise(text));
    }

    static boolean returnIt(String text) {
        return any(RETURN, normalise(text));
    }

    static boolean unwanted(String text) {
        return any(UNWANTED, normalise(text));
    }

    static boolean affirm(String text) {
        return any(AFFIRM, normalise(text));
    }

    static boolean deny(String text) {
        return any(DENY, normalise(text));
    }

    static boolean anger(String text) {
        return any(ANGER, normalise(text));
    }

    static boolean offTopic(String text) {
        return any(OFF_TOPIC, normalise(text));
    }

    /** Nothing to read: blank, or only emoji and punctuation. */
    static boolean empty(String text) {
        return text.codePoints().noneMatch(Character::isLetterOrDigit);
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
