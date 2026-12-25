package com.ndrrescue.chat;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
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
            "\\b(stop|stp|quit) (messaging|te?xting|msging|calling|sending|spamming|contacting)\\b",
            "\\b(don'?t|do not|never) (message|msg|te?xt|contact|whatsapp) (me|again)\\b",
            "\\bunsubscribe\\b|\\bopt( me)? ?out\\b|\\bremove my number\\b",
            "\\bstop (these |the |your |all |sending )?(messages?|msgs?|calls?|texts?)\\b",
            "\\b(messages?|msgs?) band (karo|kar do|kardo)\\b|\\bband karo (ye )?(messages?|msgs?)\\b",
            "\\bstop (karo|kar do|kardo|kijiye)\\b|\\b(bhejna|karna) band (karo|kar do|kardo)\\b",
            "\\b(message|msg|sms)e?s? (mat|nahi|na) (karo|bhejo|karna|bhejna|bhejiye)\\b",
            "(मैसेज|मेसेज|संदेश|एसएमएस).{0,12}(मत|ना) ?(भेज|कर)|भेजना बंद(?! ?(कर ?((दिया|दिए|दिये|दी(?![\\p{L}\\p{M}])|रखा)(?! ?(जा|कर[ोे]))|चुक)|क्यों(?! नहीं)|हो (गय|गए|चुक)|है|था))|^\\W*(स्टॉप|बंद करो)\\W*$",
            "(மெசேஜ்|செய்தி).{0,20}(அனுப்பாத|அனுப்ப வேண்டாம்)|அனுப்புவதை நிறுத்த|^\\W*(ஸ்டாப்|நிறுத்து|நிறுத்துங்கள்)\\W*$",
            "^(?!.*\\b(why|when|how|did|don'?t|dnt|not|never|has|have)\\b).*\\b(messages?|msgs?|messaging|sms|te?xts?|calls?)\\b"
                    + "[\\s,]+(please |pls )?stop( (it|them|this|now|please|pls))*+\\W*$");

    private static final String FILLER = "( (ye|yeh|apne|sab|saare|aise|mujhe|please|ab|bhi|ka|ke))*+";
    private static final String OPENING = "^((please|pls|plz|ab|aap|bhai|sir) )*";
    private static final String CLOSING = "(?=( (bhejna|karna|भेजना|करना|please|pls|ab|अब|प्लीज|प्लीज़))*\\W*$)";
    private static final String HINDI_OPENING = "^((प्लीज|प्लीज़|कृपया|अब|आप|भाई|सर) )*";
    private static final String HINDI_STOP_FIRST = HINDI_OPENING + "((बंद|रोक) ?(करो|करिए|करिये|कीजिए|कीजिये|करें"
            + "|कर दो|कर दीजिए|कर दें|दो)|(मत|न|ना) (भेजो|भेजिए|भेजें|करो|करिए|कीजिए))";
    private static final String HINDI_FILLER = "( (ये|यह|अपने|अपना|सब|सारे|ऐसे|मुझे|प्लीज|प्लीज़|कृपया|अब|भी|का|के))*+";
    private static final String TAMIL_STOP_FIRST = "^(தயவுசெய்து )?(நிறுத்து(ங்க|ங்கள்)?|அனுப்பாதீ(ங்க|ர்கள்)?)";
    private static final String TAMIL_FILLER = "( (இந்த|இந்தமாதிரி|எனக்கு|இனி|இனிமே|எல்லா|தயவுசெய்து))*+";

    /*
     * Beyond the fixed phrases above, a request to stop is "something that reaches the customer" plus
     * "do not", within one clause. Written messages always count. A phone call only counts when the
     * message is not an instruction about the delivery ("don't call, just come").
     */
    private static final List<Pattern> NO_MESSAGES = patterns(
            "(?<!bus )\\b(stop|quit)( (sending|me|us|these|this|the|your|all|any|more|of|on|with))*+ (messag\\w*|msg\\w*|sms|te?xt(s|ing)?|whats ?app\\w*|contacting|pinging|disturbing)\\b",
            "^(please )?stop (this|that)\\W*$|^no (messages?|msgs?|sms)( please)?\\W*$|\\bno more (messages?|msgs?|sms)\\b",
            "\\b(stop|quit) (bothering|disturbing|spamming|harassing) me with (messages?|msgs?|sms|texts?|calls?)\\b",
            "\\b(remove|delete) my (phone |mobile )?number\\b|\\b(mera|mere) number\\b.{0,20}\\b(hata|hatao|delete|remove|nikal)",
            "मेरा नंबर.{0,20}(हटा|निकाल|डिलीट)|संपर्क.{0,8}(?<![\\p{L}\\p{M}])(मत|न|ना|नहीं) ?(कर|चाहिए)",
            "என் நம்பர.{0,20}(நீக்க|எடுத்து)|தொடர்பு.{0,15}(வேண்டாம்|வேணாம்|செய்யாத|கொள்ளாத)",
            "அனுப்பு\\S{0,6} ?நிறுத்|(இனி|இனிமே)\\S{0,3} (எதுவும்|எதையும்) அனுப்பா",
            "\\b(don'?t|do not|stop) send(ing)?( me)? anything (any ?more|again)\\b|\\b(ab|aage se) kuch( bhi)? (mat|na) bhej",
            "(अब|आगे से) कुछ( भी)? (मत|न|ना) भेज",
            "ஸ்டாப் பண்ணு|^\\W*बंद करो( ये| यह)?( सब)?\\W*$",
            "\\b(don'?t|do not)( send( me)?)?( (call|phone|ring|msg|message|text|whats ?app) or)?( any( more)?| your| these)? (messag\\w*|msgs?|sms|te?xt(s|ing)?|whats ?app|contact|ping|disturb)\\b( me| us| this| my| again| any ?more|$)",
            "(^(please )?never|\\bnever(?=.{0,40}\\bagain\\b)) (send (me )?)?(messag\\w*|msg\\w*|sms|te?xt|whats ?app|contact|ping)",
            // "don't message or call me", the other order of "don't call or message me"
            "\\b(don'?t|do not|never) (message|msg|te?xt|whats ?app|contact) (or|nor) (call|phone|ring)( me| us| this| again| any ?more|$)",
            "\\bno more (messages?|msgs?|sms|te?xts?)\\b",
            "\\b(don'?t|do not) (want|need)\\b.{0,15}\\b(messages?|msgs?|sms|te?xts?)\\b",
            "\\b(msg|message|messages|messege|sms|whatsapp)( (aur|ab|bhi|mujhe|aage|se|please|dobara|bilkul|kabhi))*+ (mat|mt|nahi|nahin|na)( (aur|ab|bhi))? (karo|karna|kijiye|karein|karen|bhejo|bhejna|bhejiye|bhejein|chahiye)\\b",
            "\\b(mat|na) (karo|bhejo|karna|bhejna)\\b.{0,10}\\b(msg|message|messages|sms|whatsapp)\\b",
            // The stop word first: "band karo ye msg bhejna", "बंद करो ये मैसेज भेजना", "நிறுத்துங்க இந்த மெசேஜ்".
            OPENING + "band (karo|kar do|kardo|kijiye|karein|karen)" + FILLER + " (msg|message|messages|sms|whatsapp)"
                    + CLOSING,
            HINDI_STOP_FIRST + HINDI_FILLER + " (मैसेज|मेसेज|संदेश|एसएमएस)" + CLOSING,
            TAMIL_STOP_FIRST + TAMIL_FILLER + " (மெசேஜ|மெஸேஜ|செய்தி|எஸ்எம்எஸ)\\S{0,6}" + CLOSING,
            "\\b(msg|message|messages|sms|messaging|whatsapp)\\b.{0,20}\\bband (karo|kar do|kardo|kijiye|karein)\\b",
            "(मैसेज|मेसेज|संदेश|एसएमएस)\\S{0,3}( (भी|अब|मुझे|आगे|से|कभी|कृपया|बिल्कुल|दोबारा))*+ (मत|न|ना) ?(भेज|कर)",
            "(मैसेज|मेसेज|संदेश|एसएमएस)\\S{0,3}( (भी|अब|मुझे|आगे|से|कभी))*+ (नहीं|मत) ?(चाहिए|चाहिये)",
            "(मैसेज|मेसेज|संदेश|एसएमएस).{0,16}बंद ?(?!कर ?((दिया|दिए|दिये|दी(?![\\p{L}\\p{M}])|रखा)(?! ?(जा|कर[ोे]))|चुक))(कर|कीजि)",
            "(மெசேஜ|மெஸேஜ|செய்தி|எஸ்எம்எஸ)\\S{0,6}( (இனி|எதுவும்|எனக்கு|தயவுசெய்து|அனுப்புவதை))*+ ?(அனுப்பாத|அனுப்ப (வேண்டாம்|வேணாம்)|பண்ணாத|செய்யாத|(பண்ண|செய்ய) (வேண்டாம்|வேணாம்)|நிறுத்|வேண்டாம்|வேணாம்)");
    private static final List<Pattern> NO_MORE_CALLS = patterns(
            "\\b(don'?t|do not|never) (call|phone|ring)( me)?( ever)? again\\b",
            "\\b(stop|quit) (calling|phoning)\\b|\\bcall(s|ing)?\\b.{0,15}\\bband (karo|kar do|kardo|kijiye|karein)\\b",
            OPENING + "band (karo|kar do|kardo|kijiye|karein)" + FILLER + " (calls?|phone)" + CLOSING,
            HINDI_OPENING + "(बंद|रोक) ?(करो|कीजिए|करें|कर दो|दो)" + HINDI_FILLER + " (कॉल|फोन|फ़ोन)" + CLOSING);
    private static final List<Pattern> NO_CALLS = patterns(
            "\\b(don'?t|do not) (call|phone|ring)\\b( me| us| this| again| any ?more|$)",
            "(^(please )?never|\\bnever(?=.{0,30}\\bagain\\b)) (call|phone|ring)\\b",
            "\\bno more (phone )?calls?\\b",
            "\\b(call|phone)\\b.{0,12}\\b(mat|nahi|nahin|na)\\b.{0,10}\\b(karo|karna|kijiye|karein|karen|chahiye)\\b",
            "\\b(mat|na) (karo|karna)\\b.{0,10}\\b(call|phone)\\b",
            "(फोन|फ़ोन|कॉल).{0,10}(?<![\\p{L}\\p{M}])(मत|न|ना) ?कर",
            "(கால்|போன்|ஃபோன்).{0,12}(பண்ணாத|செய்யாத|(பண்ண|செய்ய) (வேண்டாம்|வேணாம்))",
            HINDI_OPENING + "(मत|न|ना) (करो|करिए|कीजिए)" + HINDI_FILLER + " (कॉल|फोन|फ़ोन)" + CLOSING,
            "^(பண்ணாதீ|செய்யாதீ)(ங்க|ர்கள்)?" + TAMIL_FILLER + " (கால்|போன்|ஃபோன்)" + CLOSING);
    /** "Don't call, I am in a meeting" or "leave it with security" is about this delivery, not about us. */
    private static final List<Pattern> DELIVERY_ASKED = patterns(
            "\\b(meeting|office|busy|security|neighbou?r|leave it)\\b|\\b(tomorrow|today|kal|parso|morning|afternoon|evening)\\b",
            "\\b(come|deliver|bring|drop)\\b|\\baa ?(jana|jao|jaana)\\b|\\b(kl|aj|tmrw|tmr|prso|prson)( ko)? aana\\b(?! (mat|nahi))|आ जा|आना|வாங்க|வந்து|கொண்டு வா");

    private static final List<Pattern> PROMISE = patterns(
            "\\b(discount|refund|cash ?back|free delivery|money back|compensation|coupon)\\b|\\d+ ?% off",
            "\\b(paise|paisa) wapas\\b|\\bfree (mein|me) (bhej|deliver)",
            // "छूट" is a discount; "कॉल छूट गया" is a missed call
            "(?<![\\p{L}\\p{M}])छूट(?![\\p{L}\\p{M}])(?! ?(गय|गई|गए|जात|जाए|जाय|रह))|डिस्काउंट|रिफंड|रिफ़ंड"
                    + "|पैसे वापस|मुफ्त|मुफ़्त",
            "தள்ளுபடி|ரீஃபண்ட்|பணத்தை திரும்ப|பணம் திரும்ப|இலவச");

    private static final List<Pattern> PAY = patterns(
            "\\b(pay|paying|payment)\\b.{0,20}\\b(online|now|link|upi|card)\\b",
            "\\b(online|upi|prepaid) (payment|pay)\\b|\\b(upi|payment) link\\b|\\bprepaid\\b",
            "\\bpay (via|by|using|through) (upi|card)\\b",
            "\\b(online|upi)\\b.{0,30}\\b(pay|payment|bhej)|\\blink bhej",
            "\\b(online|upi)\\b.{0,20}\\b(paisa|paise)\\b|\\b(paisa|paise)\\b.{0,20}\\b(online|upi)\\b",
            "ऑनलाइन.{0,20}(भुगतान|पेमेंट|पे |पैसे)|(भुगतान|पेमेंट).{0,20}ऑनलाइन|(यूपीआई|upi).{0,20}(लिंक|भेज)|लिंक भेज",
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
            "रद्द|कैंसल|कैंसिल|वापस (ही )?(ले|भेज|कर)|(ऑर्डर|आर्डर) (ही )?नहीं (किया|दिया)",
            "ரத்து|திருப்பி அனுப்ப|திரும்ப (எடுத்து|அனுப்ப)|ஆர்டர் செய்யவில்லை|ஆர்டர் பண்ணல");
    /** "I don't want it" is a return only if the message names no day. */
    private static final List<Pattern> UNWANTED = patterns(
            "\\b(don'?t|do not|no longer) (want|need) (it|this|the|that)\\b|\\bnot interested\\b",
            "\\b(don'?t|do not) (want|need) (it )?any ?more\\b",
            "\\b(nahi|nahin) chahiye\\b",
            "नहीं चाहिए",
            "வேண்டாம்");

    private static final List<Pattern> AFFIRM = patterns(
            "^\\W*(yes|yeah|yep|yup|yaa|ok|okay|sure|correct|right|done|confirm(ed)?|that'?s (right|correct)|go ahead|please do|do it)\\b",
            "^\\W*(haan|han|haa|ha|haanji|hanji|ji|bilkul|theek hai|thik hai|sahi hai|kar dijiye|kar do|kardo)\\b",
            "^\\W*(हाँ|हां|जी|बिल्कुल|ठीक है|सही है|कर दीजिए|कर दो)",
            "^\\W*(ஆம்|ஆமா|சரி|ஓகே|பண்ணுங்க|செய்யுங்க)");
    private static final List<Pattern> DENY = patterns(
            "^\\W*(no|nope|nah|nahi|nahin|mat|ji nahi|rehne do|rahne do)\\b",
            "^\\W*(नहीं|मत|जी नहीं|रहने दो|रहने दीजिए)",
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
            "\\bcancel (karo |kar do |kardo )?(the |my |this )?return\\b|\\b(return|wapsi|vapsi) (ko )?cancel\\b",
            "(वापसी|रिटर्न) (को )?(रद्द|कैंसल|कैंसिल)|ரிட்டர்ன் (கேன்சல்|ரத்து)",
            "(रद्द|कैंसल|कैंसिल|वापस) (मत|नहीं|ना )|(मत|नहीं) ?(रद्द|कैंसल|कैंसिल|वापस)",
            "(ரத்து|கேன்சல்) (செய்ய |பண்ண )?(வேண்டாம்|செய்யாதீ|பண்ணாதீ)|திருப்பி அனுப்பாத|திருப்பி அனுப்ப வேண்டாம்");
    private static final List<Pattern> NEGATION = patterns(
            "\\b(no|not|don'?t|didn'?t|never|nope|nahi|nahin|mat)\\b|नहीं|(?<![\\p{L}\\p{M}])मत(?![\\p{L}\\p{M}])|வேண்டாம்|இல்லை");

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
            patterns("\\b(don'?t|dnt|do not|never) (want (you )?to )?(stop|stp|unsubscribe)\\b",
                    "\\bband (mat|mt|na) (karo|karna|kijiye|karein)\\b(?![\\p{L}\\p{M}]* (to|toh|तो)(?![\\p{L}\\p{M}]))|\\b(mat|mt) band (karo|karna|kijiye)\\b(?![\\p{L}\\p{M}]* (to|toh|तो)(?![\\p{L}\\p{M}]))",
                    "बंद (मत|न|ना) ?(कर|कीज)(?![\\p{L}\\p{M}]* (to|toh|तो)(?![\\p{L}\\p{M}]))|(?<![\\p{L}\\p{M}])मत बंद ?(कर|कीज)",
                    "நிறுத்தாத|நிறுத்த (வேண்டாம்|வேணாம்)");

    static boolean stop(String text) {
        String said = normalise(text);
        return !any(KEEP_WRITING, said) && !writesInstead(said) && asksToStop(said);
    }

    private static boolean asksToStop(String said) {
        boolean callsMatter = !any(DELIVERY_ASKED, said);
        return any(STOP, said) || clauses(said).map(String::strip).anyMatch(part -> any(NO_MESSAGES, part)
                || any(NO_MORE_CALLS, part) || (callsMatter && any(NO_CALLS, part)));
    }

    /*
     * Talk that corrects an address without giving one the reader can take: a landmark or pincode that is
     * wrong, "wrong flat number", "not near X, near Y". Only asked once an address is already saved.
     */
    private static final Pattern LANDMARK_OR_PIN = Pattern.compile(
            "\\bland ?ma?rk\\b|\\bpin ?code\\b|लैंडमार्क|लेंडमार्क|पिन ?कोड|லேண்ட்மார்க்|பின் ?கோடு",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final List<Pattern> WRONG_PLACE = patterns(
            "\\b(flat|house|door|plot|shop|room|villa|building|tower|block|wing|gali|street|floor|address)"
                    + "( (number|no\\.?|num))?( (is|was|hai))? (wrong|incorrect|galat|not \\d)",
            "\\b(wrong|incorrect|galat) (flat|house|door|plot|building|tower|block|wing|floor|gali|street|address)\\b",
            "(मकान|घर|फ्लैट|प्लॉट|गली|पता)( नंबर)?( है)? (गलत|बदल)|गलत (मकान|घर|फ्लैट|प्लॉट|गली|पता)",
            "(வீட்டு|கதவு|பிளாட்|ப்ளாட்|தெரு|முகவரி)( எண்)? (தவறு|தப்பு|மாத்த|மாற்ற)",
            "\\bnot (near|opposite|behind|beside|next to)\\b.*\\b(near|opposite|behind|beside|next to)\\b"
                    + "|\\b(near|opposite|behind|beside|next to)\\b.*\\bnot (near|opposite|behind|beside|next to)\\b",
            "(ke paas|ke pass|के पास) (nahi|nahin|नहीं).*(ke paas|ke pass|के पास)",
            "(பக்கத்துல|பக்கத்தில்|அருகில்) இல்ல.*(பக்கத்துல|பக்கத்தில்|அருகில்)");
    private static final Pattern SAID_WRONG = Pattern.compile(
            "\\b(not|wrong|incorrect|mistake|change\\w*|correction|instead|actually|sorry|galat|badal\\w*|nahi|nahin"
                    + "|new|update\\w*|naya|nayi)\\b|गलत|बदल|नहीं|नया|नई|தவறு|தப்பு|மாத்த|மாற்ற|புதிய|இல்ல",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SAID_RIGHT = Pattern.compile(
            "\\b(correct|right|fine|ok|okay|sahi|theek|thik)\\b|सही|ठीक|சரி",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern NOT_THIS_NUMBER = Pattern.compile(
            "\\bnot \\d|\\d,? (nahi|nahin|नहीं|इल्ला|இல்ல|அல்ல)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static boolean correctsAddress(String text) {
        String said = normalise(text);
        if (any(WRONG_PLACE, said)) {
            return true;
        }
        if (!LANDMARK_OR_PIN.matcher(said).find()) {
            return false;
        }
        // "the landmark is correct" and "what is my pincode?" correct nothing
        return SAID_WRONG.matcher(said).find() || (!question(said) && !SAID_RIGHT.matcher(said).find());
    }

    /** "Thanks, the address is correct". */
    static boolean saysRight(String text) {
        String said = normalise(text);
        return SAID_RIGHT.matcher(said).find() && !SAID_WRONG.matcher(said).find();
    }

    /** "Flat 21 not 12": even with a whole address beside it, which number is meant is not certain. */
    static boolean saysNotThisNumber(String text) {
        return NOT_THIS_NUMBER.matcher(normalise(text)).find();
    }

    /*
     * "Don't call me, just message me" picks a channel; it is not a STOP. It counts only when the refusal is
     * of phone calls alone, writing is asked for in so many words, and nothing else in the message refuses or
     * stops anything. Any doubt leaves the message to the STOP rules above.
     */
    private static final int CASELESS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
            | Pattern.UNICODE_CHARACTER_CLASS;
    private static final Pattern NO_PHONE = Pattern.compile(
            "\\b(please |pls |plz |kindly )?(don't|dont|do not|never|stop|quit|no need to|no)( more)?"
                    + " (calls?|calling|phone|phoning|phone calls?|ring|ringing)\\b( me| us)?"
                    + "( on (my |the )?(phone|mobile|number))?( again| any ?more)?( please| pls)?"
                    + "|\\b(mujhe )?(call|phone) (mat|mt|nahi|nahin|na) (karo|karna|kar|kijiye|kijiyega|karein|karen|kariye"
                    + "|chahiye)\\b|\\b(mat|mt) (call|phone) (karo|karna|kijiye|karein)\\b"
                    + "|\\b(call|phone) band (karo|kar do|kardo|kijiye|karein)\\b"
                    + "|(फोन|फ़ोन|कॉल) (मत|न|ना|बंद) ?(करो|करें|करिए|करिये|कीजिए|कीजिये|करना|कर)(?![\\p{L}\\p{M}])"
                    + "|(கால்|போன்|ஃபோன்) (பண்ணாதீங்க|பண்ணாதீங்கள்|பண்ணாதீர்கள்|பண்ணாதே|செய்யாதீங்க|செய்யாதீர்கள்"
                    + "|(பண்ண|செய்ய) (வேண்டாம்|வேணாம்))(?![\\p{L}\\p{M}])", CASELESS);
    private static final Pattern WRITE_TO_ME = Pattern.compile(
            "\\b((and )?(just|only|instead|rather|please|pls|plz|kindly) )*"
                    + "(message|msg|text|whats ?app|ping|chat)( with)? (me|us)\\b"
                    + "( (here|instead|only|please|pls|on (whats ?app|chat|here)))*"
                    + "|\\b((and )?(just|only|instead|rather) )(send( (me|us))?( a| the)? )?"
                    + "(message|msg|text|sms|whats ?app)s?\\b( (me|us|here|instead|only|please|pls))*"
                    + "|\\b(message|msg|text|whats ?app|chat)(ing|s)? (here |me )?(instead|only)\\b"
                    + "|\\b((please|pls|just) )?send( (me|us))? (a |the |your )?(message|msg|text|sms|whats ?app)s?\\b"
                    + "( (here|instead|only|please|pls))*"
                    + "|\\b(message|msg|messag(es|ing)|text(s|ing)?|whats ?app(ing)?|chat(ting)?) (is |are )?"
                    + "(fine|ok|okay|better)\\b( with me)?"
                    + "|\\b((aur )?(sirf|bas) )?(message|messages|msg|sms|whats ?app)( (pe|par|me|mein))?( hi)? "
                    + "(karo|karna|kar do|kardo|kar dena|kijiye|kijiyega|karein|karen|kariye|bhejo|bhej do|bhejdo|bhejna"
                    + "|bhej dena|bhejiye|bhejein|batao|bata do|bata dena|kar)\\b( (na|please|pls|plz))?"
                    + "|((और )?(सिर्फ़|सिर्फ|बस) )?(मैसेज|मेसेज|संदेश|एसएमएस|व्हाट्सऐप|व्हाट्सएप|वॉट्सऐप|वॉट्सएप|व्हाट्सअप)"
                    + "( (पर|पे))?( ही)? (करो|करें|करिए|करिये|कीजिए|कीजिये|कर दो|कर दीजिए|कर दें|कर देना|करना|कर|भेजो|भेजें"
                    + "|भेजिए|भेजिये|भेज दो|भेज दीजिए|भेज देना|भेजना)(?![\\p{L}\\p{M}])( (ना|प्लीज|प्लीज़))?"
                    + "|(மட்டும் )?(மெசேஜ்|மெஸேஜ்|செய்தி|எஸ்எம்எஸ்|வாட்ஸ்அப்|வாட்ஸ்ஆப்|வாட்சப்)(ல|லே|ில்| மட்டும்)? "
                    + "(பண்ணுங்க|பண்ணுங்கள்|பண்ணுங்கோ|பண்ணு|அனுப்புங்க|அனுப்புங்கள்|அனுப்பு|செய்யுங்க|செய்யுங்கள்)"
                    + "(?![\\p{L}\\p{M}])", CASELESS);
    /** "Don't call and message me" may well mean neither, so it is not read as a choice of channel. */
    private static final Pattern NEITHER = Pattern.compile(
            "\\b(don't|dont|do not|never|stop|no) (call|calling|phone|ring)( me| us)? (and|&) "
                    + "(message|msg|te?xt|whats ?app)", CASELESS);
    /** Anywhere else in the message, one of these means something more is being refused. */
    private static final Pattern REFUSING = Pattern.compile(
            "\\b(no|not|don'?t|didn'?t|never|nope|nahi|nahin|mat|mt|na|or|nor|either|neither|stop|stp|quit|unsubscribe"
                    + "|opt|remove|delete|enough|band|bandh)\\b|(?<![\\p{L}\\p{M}])(या|बंद|रोक|हटा|न|ना|मत)(?![\\p{L}\\p{M}])"
                    + "|नहीं|அல்லது|நிறுத்|ஸ்டாப்|வேண்டாம்|வேணாம்|இல்லை|பண்ணாத|செய்யாத|அனுப்பாத", CASELESS);
    /** All that may stand in the same clause as the request. */
    private static final Set<String> CHANNEL_WORDS = Set.of(("please pls plz kindly just only instead here sir madam "
            + "bhai ji ok okay thanks thank you but on whatsapp chat me us rather am is fine hi yahan yahin idhar pe par "
            + "bas sirf mujhe aap प्लीज प्लीज़ कृपया जी भाई सर मुझे आप बस सिर्फ़ सिर्फ ही यहाँ यहीं यहां इधर தயவுசெய்து "
            + "ப்ளீஸ் சார் அண்ணா மட்டும் இங்க இங்கே எனக்கு").split(" "));

    static boolean writesInstead(String text) {
        String said = normalise(text);
        if (!NO_PHONE.matcher(said).find() || !WRITE_TO_ME.matcher(said).find() || NEITHER.matcher(said).find()) {
            return false;
        }
        String rest = withoutChannelWords(said);
        return !REFUSING.matcher(rest).find() && !asksToStop(rest)
                && PIECE.splitAsStream(said)
                        .filter(part -> NO_PHONE.matcher(part).find() || WRITE_TO_ME.matcher(part).find())
                        .allMatch(part -> only(withoutChannelWords(part), CHANNEL_WORDS, Set.of()));
    }

    private static String withoutChannelWords(String text) {
        return WRITE_TO_ME.matcher(NO_PHONE.matcher(text).replaceAll(" , ")).replaceAll(" , ");
    }

    /** What else such a message says, as typed, or an empty string. */
    static String withoutWritesInstead(String text) {
        String rest = withoutChannelWords(text.replace('’', '\'')).strip()
                .replaceAll("^[\\s,.;!?।]+|[\\s,;]+$", "")
                .replaceAll("(\\s*,){2,}", ",");
        return only(normalise(rest), CHANNEL_WORDS, Set.of()) ? "" : rest;
    }

    private static final Pattern PIECE = Pattern.compile(
            "[.,?!;।\n]+|\\b(and|but|also|then|aur|lekin)\\b| और | पर |लेकिन|ஆனால்|மற்றும்");

    private static final Pattern TRAILING = Pattern.compile(
            "(?:[\\s,;.!।]|\\b(?:and|but|also|then|aur|lekin)\\b|और|पर(?![\\p{L}\\p{M}])|लेकिन|ஆனால்|மற்றும்)+$",
            Pattern.UNICODE_CHARACTER_CLASS);

    /*
     * Asking for a person needs two things: words that ask (not ones that report), and someone to talk to.
     * "Delivery person", "the person who came" and "wrong person" match neither form.
     */
    private static final String SOMEONE = "(((a|an|any|some|your|the) )?((real|live|actual) )?(person|human( being)?"
            + "|someone|somebody|agent|representative|executive)\\b(?! (who|that|at|in|near|from|else)\\b)"
            + "|((a|an|your|the) )?(customer (care|service|support)|call cent(re|er)|support team)\\b)";
    private static final String HINDI_SOMEONE = "(कॉल ?सेंटर|कस्टमर केयर|ग्राहक सेवा|किसी (इंसान|आदमी|व्यक्ति|एजेंट|अधिकारी)"
            + "|इंसान|एजेंट)";
    private static final List<Pattern> PERSON = patterns(
            "\\b(want|need|wish|would like|i'd like|wanna|have)( to)? (talk|speak|chat) (to|with) " + SOMEONE,
            "\\b(can|could|may) (i|we) (please )?(talk|speak|chat) (to|with) " + SOMEONE,
            "^(please |pls |kindly )?(let me |connect me |transfer me |i want to |talk |speak )((talk|speak|chat) )?"
                    + "(to|with) " + SOMEONE,
            "\\b(please |pls )?(connect|transfer) me (to|with) " + SOMEONE,
            "\\bi (want|need) (a )?(human|real person|live agent)\\b",
            "^(please )?(human|agent|customer care|call cent(re|er))( please| pls)?$",
            "(\\b(call ?cent(er|re)|customer ?care|customer service)|\\b(kisi|ek|real) (insaan|aadmi|vyakti|banda|person"
                    + "|human|executive|agent)|\\b(insaan|human|executive|agent)) (se|ke saath)( (meri|mujhe))? "
                    + "baat (karni|karna|krni|krna|karao|karwao|karwa|kara|karana|karaiye|karwaiye)\\b",
            HINDI_SOMEONE + " (से )?(मुझे )?(मेरी )?बात (करनी|करना|कराओ|कराइए|कराइये|कराएँ|कराएं|करवाओ|करवाइए|करा|करवा)"
                    + "(?! ?(पड़|होग))",
            // "Someone" alone only when it is asked for: "I have to talk to someone at home" is not.
            "\\bkisi se( mujhe)? baat (karni (hai|he)|karao|karwao|karwa do|kara do|karaiye|karwaiye)\\b",
            "किसी से (मुझे )?बात (करनी है|कराओ|कराइए|कराइये|करवाओ|करवाइए|करा दो|करवा दो)",
            // asked for now, not "I will have to talk to my manager"
            "(?<!delivery )\\bmanager se( (meri|mujhe))? baat (karni (hai|he)|karao|karwao|karwa do|kara do|karaiye|karwaiye)\\b",
            "(?<!डिलीवरी )मैनेजर से (मुझे )?(मेरी )?बात (करनी है|कराओ|कराइए|कराइये|करवाओ|करवाइए|करा दो|करवा दो)",
            "(?<!வீட்டு )(?<![\\p{L}\\p{M}])(ஆள்|ஆளு|யாராவது|மேனேஜர)\\S{0,8}( (கிட்ட|கூட|உடன்))? பேச(ணும்| ?வேண்டும்| ?வேணும்| முடியுமா)",
            "^(தயவுசெய்து |ப்ளீஸ் )?(யாராவது|யாரையாவது) (என்னை |எனக்கு )?(கால்|போன்|ஃபோன்) பண்ண சொல்(லுங்க|லுங்கள்)",
            "(?<!வந்த )(?<!தவறான )(கால் ?சென்ட|கஸ்டமர் ?கே|வாடிக்கையாளர் சேவை|நபர|மனித|ஒருவர)"
                    + "\\S{0,8}( (கிட்ட|உடன்))? பேச(ணும்| ?வேண்டும்| ?வேணும்| விரும்பு| முடியுமா|லாமா)");

    /*
     * Whoever brings the parcel is not who is being asked for. Only words right beside the request count:
     * "the courier never came, I want a person" is a request.
     */
    private static final Pattern DELIVERER_BEFORE = Pattern.compile("(\\bdelivery( (wale|wala|vale|boy|guy|man|partner))?"
            + "|\\b(courier|rider)( (wale|wala))?|डिलीवरी( (वाले|वाला|बॉय|पार्टनर))?|कूरियर( (वाले|वाला))?"
            + "|டெலிவரி( (செய்யும்|செய்த|பையன்))?)\\s*$");
    private static final Pattern DELIVERER_AFTER = Pattern.compile("^\\s+deliver(ing|s)\\b");
    /** "Do not connect me", "no need to talk": the refusal stands just before the words that would ask. */
    private static final Pattern REFUSED_BEFORE = Pattern.compile(
            "\\b(don'?t|dont|do not|not|never|no need)( (really|actually|want|need))?( to)?\\s*$");
    /** In Hinglish and Hindi it stands just after: "baat karni nahi hai". */
    private static final Pattern REFUSED_AFTER =
            Pattern.compile("^\\s*(nahi|nahin|mat|नहीं)(\\s+(hai|he|thi|है|थी))?\\s*$");

    private static boolean asksForPerson(String piece) {
        String said = normalise(piece);
        return PERSON.stream().map(pattern -> pattern.matcher(said)).anyMatch(found -> found.find()
                && !DELIVERER_BEFORE.matcher(said.substring(0, found.start())).find()
                && !DELIVERER_AFTER.matcher(said.substring(found.end())).find()
                && !REFUSED_BEFORE.matcher(said.substring(0, found.start())).find()
                && !REFUSED_AFTER.matcher(said.substring(found.end())).find());
    }

    private static final Pattern FIRST = Pattern.compile("\\b(first|before|pehle|pahle)\\b|पहले|முதலில்");

    /** "A person first": whatever else was said waits until after that talk. */
    static boolean personFirst(String text) {
        return FIRST.matcher(normalise(text)).find();
    }

    static boolean wantsPerson(String text) {
        return PIECE.splitAsStream(normalise(text)).map(String::strip).anyMatch(Rules::asksForPerson);
    }

    /** What else the message says, or an empty string. */
    static String withoutPersonRequest(String text) {
        String kept = without(text, Rules::asksForPerson);
        return kept == null ? text : kept;
    }

    /** The message without the parts that ask us to stop, or null if the STOP cannot be told apart. */
    static String withoutStop(String text) {
        String kept = without(text, Rules::stop);
        return kept == null || kept.isEmpty() ? null : kept;
    }

    /** The message without the matching parts, or null if no single part matches. */
    private static String without(String text, Predicate<String> part) {
        StringBuilder rest = new StringBuilder();
        boolean removed = false;
        var delimiter = PIECE.matcher(text);
        int from = 0;
        while (from < text.length()) {
            boolean found = delimiter.find(from);
            int end = found ? delimiter.start() : text.length();
            int next = found ? delimiter.end() : text.length();
            if (part.test(text.substring(from, end))) {
                removed = true;
            } else {
                rest.append(text, from, next);
            }
            from = next;
        }
        // "return it, and" must read as "return it": the joining word belonged to the part taken out.
        return removed ? TRAILING.matcher(rest).replaceFirst("").strip() : null;
    }

    /**
     * Every word a bare request for a day or for paying online is made of. After a STOP nothing can be
     * asked, so one other word ("you came", "only after", "impossible") means nothing is written.
     */
    private static final Set<String> REQUEST_WORDS = Set.copyOf(Arrays.asList((
            "deliver delivery please ok okay yes kindly can could you u come bring send it the a my me parcel order "
            + "again at in on to for and also then sir madam thanks thank i will want shall today tomorrow morning "
            + "afternoon evening monday tuesday wednesday thursday friday saturday pay paying online upi link payment "
            + "by via now "
            + "kal aaj parso parson subah dopahar shaam ko ke liye de do dena jao jana aana aa aao aaiye bhej bhejo "
            + "bhejna le kar karo kardo karna dijiye ji haan mera pe par mein chahiye main karunga karungi dunga "
            + "कल आज परसों परसो सुबह दोपहर शाम को के लिए दे दो देना जाओ जाना आ आना आओ आइए भेज भेजो दीजिए कर करो "
            + "हाँ जी मेरा पार्सल पर में कृपया सोमवार मंगलवार बुधवार गुरुवार शुक्रवार शनिवार "
            + "நாளை இன்று மறுநாள் நாளன்னைக்கு காலை மதியம் மாலை காலையில் மதியத்தில் மாலையில் காலைல வாங்க வந்து கொண்டு "
            + "வா தாங்க குடுங்க கொடுங்க சரி ஆம் பார்சல் பார்சலை டெலிவரி பண்ணுங்க செய்யுங்க அனுப்புங்க").split(" ")));
    private static final Pattern DAY_AFTER_PHRASE = Pattern.compile("\\bday after( tomorrow)?\\b");

    static boolean onlyARequest(String text) {
        String said = DAY_AFTER_PHRASE.matcher(normalise(text)).replaceAll(" ");
        return TOKEN.matcher(said).results().map(match -> match.group())
                .allMatch(word -> REQUEST_WORDS.contains(word) || word.matches("\\d{1,2}(st|nd|rd|th)"));
    }

    private static final List<Pattern> HEDGED = patterns(
            "\\b(if|unless|maybe|may be|might|perhaps|not sure|shayad|agar|wait|later|think(ing)?|soch\\w*)\\b",
            "शायद|अगर|यदि|बाद में|सोच|ஒருவேளை|யோசி|என்றால்");

    /** A condition or a second thought: not an instruction to act on without asking. */
    static boolean hedged(String text) {
        return any(HEDGED, normalise(text));
    }

    /** "If", "maybe", "it depends", and spoken Tamil "-aa / -aal": not booked without a yes. */
    private static final List<Pattern> CONDITIONAL = patterns(
            "\\b(if|unless|in case|depend\\w*|maybe|may be|might|perhaps|not sure|shayad|agar|agr)\\b",
            "अगर|यदि|शायद|निर्भर",
            "ஒருவேளை|பொறுத்து|(ந்தா|ந்தால்|ஞ்சா|ஞ்சால்|ட்டா|ட்டால்|ற்றால்|ன்றால்|ன்னா|னால்|தால்|ச்சா|ச்சால்|லைனா|லேனா|போனா)(?![\\p{L}\\p{M}])");

    static boolean conditional(String text) {
        return any(CONDITIONAL, normalise(text));
    }

    static boolean promise(String text) {
        return any(PROMISE, normalise(text));
    }

    /** The customer says they will pay, or asks for the link. Only this writes without asking. */
    private static final List<Pattern> PAY_NOW = patterns(
            "\\b(i will|i'll|i shall|let me|i want to|i would like to|i'd like to|i'd rather|i would rather|i prefer to|i can|i'm going to) (just |now )?pay\\b",
            "\\b(online|upi)\\b.{0,15}\\b(pay|payment) kar(na|ni) (hai|he|chahta|chahti)\\b",
            "(पैसे|पेमेंट|भुगतान) (देने|देना|करना|करनी) (हैं|है)",
            "கட்டுறேன்|கட்டறேன்|செலுத்தறேன்|பண்றேன்",
            "\\bsend (me )?(a |the )?((upi|payment|pay) )?link\\b|\\bpaying (online|now)\\b|^\\W*(upi|online) link\\b",
            "\\b(pay|payment) (kar(ta|ti|unga|ungi| dunga| doonga| deta| dungi)|kar(u|oo)nga|d(u|oo)ng[ai])",
            "\\b(online|upi)\\b.{0,20}\\b(d(u|oo)ng[ai]|kar(ta|ti|unga|ungi| dunga))\\b|\\blink (send|bhej)",
            "(भुगतान|पेमेंट|पे ).{0,10}(करूँगा|करूंगा|करूँगी|करूंगी|करता|करती|कर दूँ|कर दूं)|लिंक भेज|पैसे दे (दूँ|दूं)",
            "செலுத்துகிறேன்|கட்டுகிறேன்|செலுத்துவேன்|கட்டுவேன்|லிங்க் அனுப்ப");
    /** Without one of these, "I will pay" may well mean cash at the door. */
    private static final List<Pattern> ONLINE_CUE = patterns(
            "\\b(online|upi|card|link|prepaid|now)\\b|ऑनलाइन|यूपीआई|लिंक|ஆன்லைன|லிங்க்");
    /** Paying the person at the door, or asking to follow the parcel: not a switch to prepaid. */
    private static final List<Pattern> NOT_PREPAID = patterns(
            "\\b(cash|cod|on delivery|at delivery|courier|rider|invoice|receipt|at the door|delivery (boy|guy|person)|track\\w*)\\b",
            "\\bwhen (he|she|it|you|they) (comes?|arrives?)\\b|नकद|कैश|ट्रैक|டிராக்|பணமாக|கேஷ்");
    private static final Pattern CLAUSE = Pattern.compile("[.,?!;।\n]|\\bbut\\b");

    /** Paying online is mentioned in a part of the message that does not refuse it. */
    static boolean pay(String text) {
        return clauses(text).anyMatch(part -> any(PAY, part) && !any(PAY_REFUSED, part) && !negated(part));
    }

    static boolean payNow(String text) {
        return !payQuestion(text) && !normalise(text).endsWith("?")
                && clauses(text).anyMatch(part -> any(PAY_NOW, part) && any(ONLINE_CUE, part) && !any(NOT_PREPAID, part)
                        && !negated(part));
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

    /** Words that may surround a yes without changing it. Anything else and it is not taken as one. */
    private static final Set<String> YES_WORDS = Set.of(("yes yeah yep yup yaa ok okay sure correct right done confirm "
            + "confirmed please go ahead do it that's thats and sir madam thanks thank you haan han haa ha haanji hanji "
            + "ji bilkul theek thik hai sahi kar karo kardo dijiye bas just हाँ हां जी ठीक है सही बिल्कुल कर दो दीजिए करो "
            + "करें ही ஆம் ஆமா ஆமாம் ஆமாங்க சரி சரிங்க ஓகே பண்ணுங்க செய்யுங்க இனி").split(" "));
    private static final Set<String> WHEN_WORDS = Set.of(("tomorrow today morning afternoon evening at in the kal aaj "
            + "parso subah dopahar shaam ko कल आज परसों सुबह दोपहर शाम को நாளை இன்று காலை மதியம் மாலை").split(" "));
    private static final Pattern PAY_PHRASE = phrase(
            "send( me)?( the| a)?( payment| upi)? link|pay( it)? online|online (pay )?(kar do|kardo|karo)|"
                    + "(payment |upi )?link bhej( do)?|लिंक भेज( दो| दीजिए)?|லிங்க் அனுப்பு(ங்க|ங்கள்)?");
    private static final Pattern RETURN_PHRASE = phrase(
            "(return|cancel)( it| this| the (parcel|order))?( to the seller)?|(send|take) (it |this )?back|"
                    + "i (never|didn't|did not) order(ed)?( it| this)?|wapas (bhej|le|karo|kar)( do| lo| jao| dijiye)?|"
                    + "वापस (ही )?(भेज|ले|करो|कर)( दो| लो| दीजिए)?|திருப்பி அனுப்(புங்கள்|புங்க|பிடுங்க)");
    private static final Pattern UNWANTED_PHRASE = phrase(
            "(i )?(don't|dont|do not) (want|need) (it|this|the parcel)( any ?more)?|not interested|nahi chahiye|"
                    + "नहीं चाहिए|வேண்டாம்");
    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{M}\\p{N}']+");

    private static Pattern phrase(String body) {
        return Pattern.compile("(?<![\\p{L}\\p{M}])(" + body + ")(?![\\p{L}\\p{M}])", Pattern.UNICODE_CHARACTER_CLASS);
    }

    private static boolean only(String text, Set<String> allowed, Set<String> alsoAllowed) {
        return TOKEN.matcher(text).results().map(m -> m.group())
                .allMatch(word -> allowed.contains(word) || alsoAllowed.contains(word));
    }

    /** Hesitation, cash, or a condition: what follows the "ok" is not agreement. */
    private static final List<Pattern> HOLDING_BACK = patterns(
            "\\b(wait|later|hold|minute|min|think|thinking|but|first|cash|cod|baad|lekin|funny)\\b|\\bruk\\w*|\\bsoch\\w*|\\bha ha\\b",
            "रुक|बाद में|सोच|लेकिन|कैश|नकद|இருங்க|அப்புறம்|ஆனால்|யோசி|பணமாக|கேஷ்");
    private static final List<Pattern> QUESTION = patterns(
            "\\?\\s*$|\\b(why|what happens|how)\\b|^\\W*(will|can|should|if|kyu\\w*|kya)\\b|क्यों|क्या|ஏன்|என்ன");

    /** A yes that can carry an irreversible or money action: nothing in it takes it back. */
    static boolean clearYes(String text) {
        String said = normalise(text);
        String rest = RETURN_PHRASE.matcher(PAY_PHRASE.matcher(said).replaceAll(" ")).replaceAll(" ");
        return affirm(said) && !question(said) && only(rest, YES_WORDS, WHEN_WORDS);
    }

    static boolean holdingBack(String text) {
        return any(HOLDING_BACK, normalise(text));
    }

    static boolean question(String text) {
        return any(QUESTION, normalise(text));
    }

    /** Words that only press a yes harder. */
    private static final Set<String> EMPHASIS = Set.of(("final finally pakka pakki definitely absolutely sure only "
            + "100 फाइनल पक्का पक्की कन्फर्म ही கண்டிப்பா கண்டிப்பாக உறுதி உறுதியா தான்").split(" "));

    /**
     * The answer to "shall we return it?": a yes, the return said again, and nothing but emphasis. A "no",
     * a condition, a question or any other request has a word outside these sets.
     */
    static boolean confirmsReturn(String text) {
        String said = normalise(text);
        String rest = RETURN_PHRASE.matcher(said).replaceAll(" ");
        return affirm(said) && !question(said) && !rest.equals(said) && only(rest, YES_WORDS, EMPHASIS);
    }

    /** Saying "return it" again, not refusing it or asking about it. */
    static boolean insistsOnReturn(String text) {
        String said = normalise(text);
        String rest = RETURN_PHRASE.matcher(UNWANTED_PHRASE.matcher(said).replaceAll(" ")).replaceAll(" ");
        // Something was said again, and nothing but filler and "no" stands around it.
        return !question(said) && !rest.equals(said) && only(rest, YES_WORDS, Set.of("no", "nahi", "नहीं"));
    }

    /** A return asked for in its own right, not only asked about ("will I get a refund if I return it?"). */
    static boolean asksForReturn(String text) {
        return clauses(text).anyMatch(part -> any(RETURN, part) && !question(part) && !part.contains(" if "));
    }

    static boolean deny(String text) {
        return any(DENY, normalise(text));
    }

    /** "I didn't ask to cancel", "रिटर्न नहीं करना": the parcel is to be kept. */
    private static final List<Pattern> REFUSES_RETURN = patterns(
            "\\b(don'?t|do not|didn'?t|did not|never|not|no)( (want|wanted|ask|asked|say|said|tell|told|mean|meant))?"
                    + "( (you|me|us))?( (to|for|a|the|any))? (cancel\\w*|return\\w*|send(ing)? (it |this )?back|rto)\\b",
            "\\b(return|cancel|wapas|wapsi|vapas)\\b.{0,12}\\b(nahi|nahin|mat|na)\\b"
                    + "|\\b(nahi|nahin|mat)\\b.{0,12}\\b(return|cancel|wapas)\\b",
            "(रिटर्न|वापस|वापसी|कैंसल|कैंसिल|रद्द).{0,8}(नहीं|मत)|(नहीं|मत).{0,8}(रिटर्न|वापस|वापसी|कैंसल|कैंसिल|रद्द)",
            "(ரிட்டர்ன்|ரத்து|கேன்சல்|திருப்பி|திரும்ப).{0,12}(வேண்டா|வேணாம்|பண்ணாத|பண்ணாதீ|செய்யாத|அனுப்பாத)");

    static boolean refusesReturn(String text) {
        return keeps(text) || any(REFUSES_RETURN, normalise(text));
    }

    /** Still about sending it back, or about having said so already. */
    private static final List<Pattern> PRESSES = patterns(
            "\\b(return\\w*|cancel\\w*|wapas|wapsi|vapas|rto)\\b|ரிட்டர்ன்|ரத்து|கேன்சல்|திருப்பி|திரும்ப"
                    + "|रिटर्न|वापस|वापसी|कैंसल|कैंसिल|रद्द",
            "\\b(i said|i told|i already|already (said|told)|told you|bola|boli|bol (chuka|chuki|diya)|kaha na"
                    + "|keh (diya|chuka))\\b|कह (दिया|चुका)|बोल (दिया|चुका)|கூறினேன்|சொன்னேன்|சொல்லிட்டேன்");

    static boolean pressesReturn(String text) {
        return returnIt(text) || unwanted(text) || any(PRESSES, normalise(text));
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

    private static final Pattern PART = Pattern.compile(
            "[.,?!;।\n]|\\b(and|also|but|aur|plus)\\b| और |மேலும்|அப்புறம்");
    private static final List<Pattern> ASKING = patterns(
            "\\b(please|can you|could|want|need|also|kindly|change|send|make|chahiye|karo|kar do)\\b|करें|करो|चाहिए|வேண்டும்|பண்ணுங்க|செய்யுங்க");

    /** Parts of the message, three words or more, in which no rule found anything. */
    static List<String> unexplained(String text, LocalDate today) {
        return PART.splitAsStream(normalise(text))
                .map(String::strip)
                .filter(part -> part.split("\\s+").length >= 3)
                .filter(part -> !explained(part, today))
                .toList();
    }

    /** An unexplained part that reads like a request must not be passed over in silence. */
    static boolean asksForSomething(List<String> parts) {
        return parts.stream().anyMatch(part -> any(ASKING, part));
    }

    private static boolean explained(String part, LocalDate today) {
        RescheduleParser.Parsed said = RescheduleParser.parse(part, today);
        return said.date() != null || said.slot() != null || said.ambiguous() || !said.refusedDates().isEmpty()
                || !said.refusedSlots().isEmpty() || pay(part) || payNow(part) || returnIt(part) || unwanted(part)
                || keeps(part) || anger(part)
                // "please do the other thing" starts like a yes and is not one
                || (part.split("\\s+").length <= 4 && (affirm(part) || deny(part))) || offTopic(part) || promise(part)
                || stop(part);
    }

    /** Unicode classes, so that \W never swallows Hindi or Tamil words as if they were punctuation. */
    private static List<Pattern> patterns(String... regexes) {
        return Arrays.stream(regexes).map(r -> Pattern.compile(r, Pattern.UNICODE_CHARACTER_CLASS)).toList();
    }
}
