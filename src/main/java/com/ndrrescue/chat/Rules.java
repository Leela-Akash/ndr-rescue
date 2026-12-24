package com.ndrrescue.chat;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * What a message asks for, in English, Hinglish, Hindi and Tamil, read with plain patterns:
 * no network and no model. Indic words are matched without \b because vowel signs break words.
 */
final class Rules {

    /** "stop" alone, or stop/no more messages. Not "stop wasting my time", which is only anger. */
    private static final List<Pattern> STOP = patterns(
            "^\\W*(please |pls )?(stop|unsubscribe)( (it|all|now|please|pls))*+\\W*$",
            "^\\W*stop\\s*[.!,\\n]",
            "\\b(stop|quit) (messaging|texting|msging|calling|sending|spamming|contacting)\\b",
            "\\b(don'?t|do not|never) (message|msg|text|contact|whatsapp) (me|again)\\b",
            "\\bunsubscribe\\b|\\bopt( me)? ?out\\b|\\bremove my number\\b",
            "\\bstop (these |the |your |all |sending )?(messages?|msgs?|calls?|texts?)\\b",
            "\\b(messages?|msgs?) band (karo|kar do|kardo)\\b|\\bband karo (ye )?(messages?|msgs?)\\b",
            "\\bstop (karo|kar do|kardo|kijiye)\\b|\\b(bhejna|karna) band (karo|kar do|kardo)\\b",
            "\\b(message|msg|sms)e?s? (mat|nahi|na) (karo|bhejo|karna|bhejna|bhejiye)\\b",
            "(मैसेज|मेसेज|संदेश|एसएमएस).{0,12}(मत|ना) ?(भेज|कर)|भेजना बंद|^\\W*(स्टॉप|बंद करो)\\W*$",
            "(மெசேஜ்|செய்தி).{0,20}(அனுப்பாத|அனுப்ப வேண்டாம்)|அனுப்புவதை நிறுத்த|^\\W*(ஸ்டாப்|நிறுத்து|நிறுத்துங்கள்)\\W*$");

    private static final List<Pattern> PROMISE = patterns(
            "\\b(discount|refund|cash ?back|free delivery|money back|compensation|coupon)\\b|\\d+ ?% off",
            "\\b(paise|paisa) wapas\\b|\\bfree (mein|me) (bhej|deliver)",
            "छूट|डिस्काउंट|रिफंड|रिफ़ंड|पैसे वापस|मुफ्त|मुफ़्त",
            "தள்ளுபடி|ரீஃபண்ட்|பணத்தை திரும்ப|பணம் திரும்ப|இலவச");

    private static final List<Pattern> PAY = patterns(
            "\\b(pay|paying|payment)\\b.{0,20}\\b(online|now|link|upi|card)\\b",
            "\\b(online|upi|prepaid) (payment|pay)\\b|\\b(upi|payment) link\\b|\\bprepaid\\b",
            "\\bpay (via|by|using|through) (upi|card)\\b",
            "\\b(online|upi)\\b.{0,30}\\b(pay|payment|bhej)|\\blink bhej",
            "ऑनलाइन.{0,20}(भुगतान|पेमेंट|पे )|(भुगतान|पेमेंट).{0,20}ऑनलाइन|(यूपीआई|upi).{0,20}(लिंक|भेज)|लिंक भेज",
            "ஆன்லைன|upi.{0,20}(லிங்க்|அனுப்ப)|லிங்க் அனுப்ப");
    private static final List<Pattern> PAY_QUESTION = patterns(
            "\\b(can|could|may) (i|we)\\b|\\bis (it|that) possible\\b|\\bdo you (take|accept)\\b|\\bis .* available\\b",
            "\\b(sakta|sakti|sakte)\\b.{0,12}\\?|\\bkya\\b.{0,60}\\b(sakta|sakti|sakte)\\b",
            "क्या.{0,60}(सकता|सकती|सकते)",
            "லாமா|முடியுமா");
    private static final List<Pattern> PAY_REFUSED = patterns(
            "\\b(not|no|don'?t|can'?t|cannot|won'?t)\\b[^.,?!]{0,15}\\b(pay online|online|upi|prepaid)\\b",
            "\\bonline (pay |payment )?(nahi|nahin)\\b|ऑनलाइन नहीं");

    /** Words that mean "take it back" whatever else the message says. */
    private static final List<Pattern> RETURN = patterns(
            "\\bcancel\\b|\\breturn (it|this|the|my)\\b|\\bsend (it|this) back\\b|\\btake (it|this) back\\b",
            "\\bnever ordered\\b|\\b(did ?n'?t|did not) order\\b|^\\W*return\\W*$",
            "\\bwapas (le (jao|lo)|bhej|kar)|\\breturn (kar|karo|kardo)\\b|\\border (hi )?(nahi|nahin) (kiya|kia)\\b",
            "रद्द|कैंसल|कैंसिल|वापस (ले|भेज|कर)|(ऑर्डर|आर्डर) (ही )?नहीं (किया|दिया)",
            "ரத்து|திருப்பி அனுப்ப|திரும்ப (எடுத்து|அனுப்ப)|ஆர்டர் செய்யவில்லை|ஆர்டர் பண்ணல");
    /** "I don't want it" is a return only if the message names no day. */
    private static final List<Pattern> UNWANTED = patterns(
            "\\b(don'?t|do not|no longer) (want|need) (it|this|the|that)\\b|\\bnot interested\\b",
            "\\b(don'?t|do not) (want|need) (it )?any ?more\\b",
            "\\b(nahi|nahin) chahiye\\b",
            "नहीं चाहिए",
            "வேண்டாம்");

    private static final List<Pattern> AFFIRM = patterns(
            "^\\W*(yes|yeah|yep|yup|ok|okay|sure|correct|right|confirm(ed)?|that'?s (right|correct)|go ahead|please do)\\b",
            "^\\W*(haan|han|haa|ji|theek hai|thik hai|sahi hai)\\b",
            "^\\W*(हाँ|हां|जी|ठीक है|सही है)",
            "^\\W*(ஆம்|ஆமாம்|சரி)");
    private static final List<Pattern> DENY = patterns(
            "^\\W*(no|nope|nah|nahi|nahin|mat|ji nahi)\\b",
            "^\\W*(नहीं|मत|जी नहीं)",
            "^\\W*(இல்லை|வேண்டாம்)");

    private static final List<Pattern> ANGER = patterns(
            "\\b(useless|stupid|idiot|nonsense|rubbish|shut up|leave me alone|wasting my time|fed up|fraud|scam)\\b",
            "\\b(bekaar|bekar|bakwas|pareshan|dimaag|pagal)\\b",
            "बेकार|बकवास|परेशान|दिमाग",
            "தொல்லை|தொந்தரவு|முட்டாள்|வேஸ்ட்");
    private static final List<Pattern> OFF_TOPIC = patterns(
            "\\b(cricket|score|match|weather|joke|movie|song|recipe|recommend|who won|election|mausam|gaana)\\b",
            "\\b(accha|achha) (phone|mobile)\\b",
            "क्रिकेट|मैच|मौसम|चुटकुला|फिल्म|गाना",
            "மேட்ச்|கிரிக்கெட்|வானிலை|ஜோக்|பாட்டு|ஜெயித்த");

    /** Words about reaching the customer. Without one, a model's "stop" is only anger. */
    private static final List<Pattern> CONTACT = patterns(
            "\\b(messag\\w*|msg\\w*|sms|text\\w*|call\\w*|phone|contact\\w*|whats ?app|number|ping\\w*)\\b",
            "मैसेज|मेसेज|संदेश|फोन|फ़ोन|कॉल|नंबर",
            "மெசேஜ்|செய்தி|போன்|கால்|அழைக்க|நம்பர்");

    /** "Don't cancel it", "cancel mat karo": the customer wants to keep the parcel. */
    private static final List<Pattern> KEEPS = patterns(
            "\\b(don'?t|do not|never|not to) (cancel|return|send (it |this )?back|take (it |this )?back)\\b",
            "\\b(cancel|return|wapas) (mat|nahi|nahin|na)\\b|\\b(mat|nahi|nahin) (cancel|return|wapas)\\b",
            "\\bkeep (it|this|the)\\b",
            "(रद्द|कैंसल|कैंसिल|वापस) (मत|नहीं|ना )|(मत|नहीं) ?(रद्द|कैंसल|कैंसिल|वापस)",
            "(ரத்து|கேன்சல்) (செய்ய |பண்ண )?(வேண்டாம்|செய்யாதீ|பண்ணாதீ)|திருப்பி அனுப்பாத|திருப்பி அனுப்ப வேண்டாம்");
    private static final List<Pattern> NEGATION = patterns(
            "\\b(no|not|don'?t|never|nope|nahi|nahin|mat)\\b|नहीं|(?<![\\p{L}\\p{M}])मत(?![\\p{L}\\p{M}])|வேண்டாம்|இல்லை");

    private Rules() {
    }

    static boolean keeps(String text) {
        return any(KEEPS, normalise(text));
    }

    static boolean negated(String text) {
        return any(NEGATION, normalise(text));
    }

    static boolean mentionsContact(String text) {
        return any(CONTACT, normalise(text));
    }

    private static final List<Pattern> KEEP_WRITING =
            patterns("\\b(don'?t|do not|never) (stop|unsubscribe)\\b");

    static boolean stop(String text) {
        String said = normalise(text);
        return any(STOP, said) && !any(KEEP_WRITING, said);
    }

    static boolean promise(String text) {
        return any(PROMISE, normalise(text));
    }

    /** The customer says they will pay, or asks for the link. Only this writes without asking. */
    private static final List<Pattern> PAY_NOW = patterns(
            "\\b(i will|i'll|i shall|let me|i want to|i would like to|i can|i'm going to) (just |now )?pay\\b",
            "\\bsend (me )?(a |the )?((upi|payment|pay) )?link\\b|\\bpaying (online|now)\\b|^\\W*(upi|online) link\\b",
            "\\b(pay|payment) (kar(ta|ti|unga|ungi| dunga| doonga| deta| dungi)|kar(u|oo)nga|d(u|oo)ng[ai])",
            "\\b(online|upi)\\b.{0,20}\\b(d(u|oo)ng[ai]|kar(ta|ti|unga|ungi| dunga))\\b|\\blink (send|bhej)",
            "(भुगतान|पेमेंट|पे ).{0,10}(करूँगा|करूंगा|करूँगी|करूंगी|करता|करती|कर दूँ|कर दूं)|लिंक भेज|पैसे दे (दूँ|दूं)",
            "செலுத்துகிறேன்|கட்டுகிறேன்|செலுத்துவேன்|கட்டுவேன்|லிங்க் அனுப்ப");
    private static final Pattern CLAUSE = Pattern.compile("[.,?!;।\n]|\\bbut\\b");

    /** Paying online is mentioned in a part of the message that does not refuse it. */
    static boolean pay(String text) {
        return clauses(text).anyMatch(part -> any(PAY, part) && !any(PAY_REFUSED, part) && !negated(part));
    }

    static boolean payNow(String text) {
        return !payQuestion(text) && !normalise(text).endsWith("?")
                && clauses(text).anyMatch(part -> any(PAY_NOW, part) && !negated(part));
    }

    private static Stream<String> clauses(String text) {
        return CLAUSE.splitAsStream(normalise(text));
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
        return any(AFFIRM, normalise(text)) && !deny(text);
    }

    static boolean deny(String text) {
        return any(DENY, normalise(text));
    }

    /** One word of refusal, as in answering "shall we return it?" with "no". */
    static boolean bareNo(String text) {
        return deny(text) && normalise(text).split("\\s+").length == 1;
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

    static String normalise(String text) {
        return text.toLowerCase(Locale.ROOT).replace('’', '\'').strip();
    }

    private static boolean any(List<Pattern> patterns, String text) {
        return patterns.stream().anyMatch(p -> p.matcher(text).find());
    }

    /** Unicode classes, so that \W never swallows Hindi or Tamil words as if they were punctuation. */
    private static List<Pattern> patterns(String... regexes) {
        return Arrays.stream(regexes).map(r -> Pattern.compile(r, Pattern.UNICODE_CHARACTER_CLASS)).toList();
    }
}
