package com.ndrrescue.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** STOP, yes/no, short forms and payment intent, without any model. */
class UnderstandingTest {

    private static final LocalDate THURSDAY = LocalDate.of(2026, 12, 24);

    @ParameterizedTest
    @ValueSource(strings = {
        "please don't send me any more messages", "stop sending me texts", "no more calls please",
        "do not contact me ever again", "never message this number again", "i don't want your messages",
        "mujhe aage se msg mat bhejna", "ab koi message mat karo", "mujhe sms nahi chahiye",
        "aap log call karna band karo", "message bhejna band kijiye",
        "कृपया मुझे आगे से कोई मैसेज न भेजें।", "मुझे दोबारा फोन मत करना", "संदेश भेजना बंद कीजिए",
        "मुझे आपके मैसेज नहीं चाहिए",
        "எனக்கு இனி எந்த மெசேஜும் அனுப்ப வேண்டாம்", "இனிமே கால் பண்ணாதீங்க", "செய்தி அனுப்புவதை நிறுத்துங்கள்",
        "எனக்கு மெசேஜ் அனுப்பாதீங்க", "STOP"})
    void aRequestToStopIsAnOptOut(String text) {
        assertThat(Rules.stop(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "stop wasting my time", "I didn't get any message", "please don't stop messaging me",
        "don't call, just come tomorrow evening", "message nahi aaya", "call mat karna, kal shaam ko aa jana",
        "मैसेज नहीं मिला", "तुम लोग बेकार हो, परेशान मत करो", "कॉल मत करना, कल शाम को आ जाना",
        "மெசேஜ் வரவில்லை", "I will message you later", "send me a message when you arrive",
        "cancel the order, don't send it", "you people never call before coming",
        "फोन नहीं आया था मुझे", "இனி பார்சல் அனுப்ப வேண்டாம்"})
    void otherMessagesAreNot(String text) {
        assertThat(Rules.stop(text)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "I want to talk to a person", "can I speak to someone?", "please connect me to customer care",
        "I need to talk with a real person", "let me talk to an agent", "I want a human", "customer care please",
        "call centre se baat karni hai", "customer care se baat karao", "kisi insaan se baat karni hai",
        "मुझे किसी व्यक्ति से बात करनी है", "कॉल सेंटर से बात करनी है", "कस्टमर केयर से बात कराइए",
        "எனக்கு ஒரு நபரிடம் பேச வேண்டும்", "கால் சென்டரிடம் பேச வேண்டும்", "கஸ்டமர் கேர் கிட்ட பேசணும்",
        "deliver tomorrow morning, and I want to talk to a person",
        "parcel nahi aaya mujhe customer care se baat karni hai", "पार्सल नहीं आया मुझे कस्टमर केयर से बात करनी है",
        "I did not get my parcel I want to talk to a person", "no I want to talk to a person",
        "I want to talk to a person not a bot", "kisi se baat karni hai", "agent se baat karni hai",
        "एजेंट से बात कराओ",
        "courier nahi aaya customer care se baat karni hai", "the delivery boy never came I want to talk to a person",
        "customer care se baat karao parcel nahi aaya", "कस्टमर केयर से बात कराओ पार्सल नहीं आया",
        "customer care se baat karao nahi to cancel",
        "டெலிவரி செய்யவில்லை எனக்கு ஒருவரிடம் பேச வேண்டும்",
        "manager se baat karao", "mujhe manager se baat karni hai", "मैनेजर से बात कराओ",
        "எனக்கு ஒரு ஆள் கிட்ட பேசணும்", "பாட் வேணாம், யாராவது கால் பண்ண சொல்லுங்க", "மேனேஜர் கிட்ட பேசணும்"})
    void clearlyAsksForAPerson(String text) {
        assertThat(Rules.wantsPerson(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "the delivery person did not come", "I want to talk to the delivery person", "can I talk to the delivery boy",
        "the person who came was rude", "I want to talk to the person who came", "you gave it to the wrong person",
        "wrong person", "I don't want to talk to a person", "please talk to someone at the gate",
        "I spoke to customer care yesterday", "give it to another person", "call me before you come",
        "delivery agent se baat karni hai", "customer care se baat ho gayi thi", "kisi insaan se baat nahi karni",
        "डिलीवरी वाले से बात करनी है", "गलत व्यक्ति को दे दिया", "डिलीवरी एजेंट से बात हुई थी",
        "டெலிவரி நபரிடம் பேச வேண்டும்", "வந்த நபரிடம் பேசினேன்", "தவறான நபருக்கு கொடுத்தீர்கள்",
        "tomorrow morning", "STOP",
        "delivery wale insaan se baat karni hai", "डिलीवरी वाले इंसान से बात करनी है",
        "டெலிவரி செய்யும் நபரிடம் பேச வேண்டும்", "I want to talk to the executive delivering my parcel",
        "delivery agent se baat karni hai abhi", "do not connect me to customer care",
        "no need to connect me to an agent", "customer care se baat karni nahi hai",
        "ghar pe kisi se baat karna padega, kal batata hu", "घर पर किसी से बात करना पड़ेगा",
        "manager se baat karna padega, kal batata hu", "office me manager se baat karni thi isliye call nahi uthaya",
        "डिलीवरी मैनेजर से बात हुई थी", "delivery manager se baat karni hai", "டெலிவரி ஆள் கிட்ட பேசணும்",
        "வீட்டு ஆள் கிட்ட பேசணும்", "வீட்டில் ஆள் இருக்காங்க, பேசிட்டு சொல்றேன்",
        "வரும்போது யாராவது கால் பண்ண சொல்லுங்க"})
    void otherTalkOfPeopleIsNotAsking(String text) {
        assertThat(Rules.wantsPerson(text)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"yes", "ys", "yaa", "yup", "yes please", "ok done", "haanji", "ji haan", "bilkul",
        "theek hai", "kar dijiye", "हाँ", "जी हाँ", "बिल्कुल", "सही है", "कर दीजिए",
        "ஆமா", "ஆமாங்க", "சரிங்க", "ஓகே", "பண்ணுங்க", "ஆம், சரி"})
    void spokenFormsOfYes(String text) {
        assertThat(Rules.affirm(Words.normalise(text).text())).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"no", "nope", "nahi ji", "nhi", "rehne do", "नहीं", "रहने दो", "இல்ல", "வேணாம்",
        "வேண்டாம்"})
    void spokenFormsOfNo(String text) {
        String said = Words.normalise(text).text();
        assertThat(Rules.deny(said)).isTrue();
        assertThat(Rules.affirm(said)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
        "tmrw evng, 2026-12-25, evening", "2moro mrng plz, 2026-12-25, morning", "kl subh, 2026-12-25, morning",
        "prso dopher ko, 2026-12-26, afternoon", "aj sham, 2026-12-24, evening",
        "कल साम को, 2026-12-25, evening", "परसो सुभह, 2026-12-26, morning", "आज दोपहेर, 2026-12-24, afternoon",
        "நாளைக்கி சாய்ந்தரம், 2026-12-25, evening", "சனிகிழம மத்யானம், 2026-12-26, afternoon",
        "28 tarik ko subah, 2026-12-28, morning", "28 tareek shaam ko, 2026-12-28, evening"})
    void knownShortFormsAreCertain(String text, LocalDate date, String slot) {
        Words.Normalised said = Words.normalise(text);
        RescheduleParser.Parsed parsed = RescheduleParser.parse(said.text(), THURSDAY);

        assertThat(parsed.date()).isEqualTo(date);
        assertThat(parsed.slot()).isEqualTo(slot);
        assertThat(said.guessed()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"saturdya morning", "tomorow evenign", "firday afternon"})
    void aCloseMisspellingIsOnlyAGuess(String text) {
        Words.Normalised said = Words.normalise(text);

        assertThat(RescheduleParser.parse(said.text(), THURSDAY).date()).isNotNull();
        assertThat(said.guessed()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"I have the money", "I am moving house", "kal shaam"})
    void ordinaryWordsAreNotCorrected(String text) {
        assertThat(Words.normalise(text).guessed()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"I'd rather pay online this time", "I would like to pay by UPI", "i want to pay online",
        "mujhe online pay karna hai", "मुझे ऑनलाइन पैसे देने हैं", "நான் ஆன்லைன்ல பணம் கட்டுறேன்",
        "send me the payment link"})
    void sayingYouWillPayOnline(String text) {
        assertThat(Rules.payNow(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"I will pay cash at the door", "i want to pay in cash", "cash de dunga",
        "मैं नकद पैसे दूँगा", "நான் பணமாகவே கட்டுறேன்", "I will pay when it arrives", "can I pay online?"})
    void payingCashNeverSwitchesToPrepaid(String text) {
        assertThat(Rules.payNow(text)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"कृपया मुझे दोबारा संपर्क न करें", "mera number hata do apni list se", "delete my number",
        "leave me alone, no messages", "stop this", "ஸ்டாப் பண்ணுங்க", "बंद करो ये सब", "என்னை தொடர்பு கொள்ள வேண்டாம்"})
    void moreWaysOfAskingToStop(String text) {
        assertThat(Rules.stop(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"don't call me, I am in a meeting. Tomorrow evening",
        "don't call me I will be at the office tomorrow", "Please do not call, leave it with the security",
        "near bus stop send me a message when you reach", "aapka message mila parcel nahi chahiye",
        "மெசேஜ் பார்த்தேன் பார்சல் வேண்டாம்", "I don't want to stop messages",
        "आपका मैसेज मिला, सामान नहीं चाहिए"})
    void mentioningMessagesOrCallsIsNotAnOptOut(String text) {
        assertThat(Rules.stop(text)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ok wait", "ok let me think", "ji ek minute rukiye", "ha ha very funny", "ok cash only",
        "ok cash dunga", "haan cash hi dunga", "ok no", "ok don't", "sure, but not now", "kar do mat",
        "ok why should I", "ठीक है, रुकिए", "சரி, கொஞ்சம் இருங்க"})
    void somethingThatOnlyStartsLikeAYesIsNotOne(String text) {
        assertThat(Rules.clearYes(text)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"yes", "yes please go ahead and return it", "haan online kar do", "हाँ, सही है",
        "ஆம், சரி", "ஆமா, திருப்பி அனுப்புங்க", "ok tomorrow morning"})
    void aPlainYes(String text) {
        assertThat(Rules.clearYes(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"I can pay only cash now", "I will pay cash now", "I want to pay cash on delivery now",
        "let me pay when it arrives now", "I will pay the delivery boy by card", "I'll pay by card when he comes",
        "send me the link to track", "tracking link bhej do", "ट्रैकिंग लिंक भेजो"})
    void neitherCashNorATrackingLinkIsPrepaid(String text) {
        assertThat(Rules.payNow(text)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"right, I'll take the parcel", "sure, send the parcel", "ok deliver it", "ha, parcel chahiye",
        "ok one sec", "ok give me a sec", "ok, give me some time", "sure, I'll pay at the door",
        "ok I will pay on delivery", "ok tomorrow morning, I'll give money to the delivery boy",
        "ok kal subah, ghar pe paise dunga"})
    void onlyAWholeYesCounts(String text) {
        assertThat(Rules.clearYes(text)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"did you cancel my order", "who told you to cancel", "who said cancel",
        "are you going to cancel it", "did I say cancel", "cancel kyun karoge", "cancel panna vendam",
        "cancel pannadheenga", "no don't return it", "no, I don't want to cancel"})
    void talkingAboutAReturnIsNotInsisting(String text) {
        assertThat(Rules.insistsOnReturn(text)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"return it", "no I don't want it, return it", "yes I don't want it", "I don't want it",
        "cancel it please", "हाँ वापस ही भेज दो", "இனி வேண்டாம், திருப்பி அனுப்புங்கள்", "nahi chahiye, wapas bhej do"})
    void sayingItAgainIsInsisting(String text) {
        assertThat(Rules.insistsOnReturn(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"I will pay by card at delivery", "I will pay by upi to the courier",
        "send me the link for the invoice"})
    void payingAtTheDoorInOtherWords(String text) {
        assertThat(Rules.payNow(text)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"no message received yet", "no msg came from the courier", "no sms for the OTP",
        "please delete the old house number and use 14", "remove flat number 4, it is flat number 5",
        "flat number hata do, house number 7 likho", "मकान नंबर 4 हटाकर 5 लिखें", "number pe call karna jab nikal jao",
        "ஸ்டாப் பண்ண வேண்டாம்", "don't send anything to the old address", "இனி பார்சல் அனுப்ப வேண்டாம்"})
    void editsAndComplaintsAreNotOptOuts(String text) {
        assertThat(Rules.stop(text)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"message bilkul mat bhejo", "message kabhi mat karna mujhe", "मैसेज कृपया न भेजें",
        "stop bothering me with messages", "do not call me again, I am busy", "no more messages", "no messages please",
        "do not call or msg this number again", "எனக்கு மெசேஜ் அனுப்புறத நிறுத்துங்க",
        "தயவு செய்து தொந்தரவு பண்ணாதீங்க, இனி எதுவும் அனுப்பாதீங்க", "don't send me anything again",
        "अब कुछ भी मत भेजना", "aage se kuch mat bhejna"})
    void stopsThatMustNotBeLost(String text) {
        assertThat(Rules.stop(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"कॉल छूट गया", "आपका कॉल छूट गया था", "डिलीवरी छूट गई, कल भेज दीजिए",
        "मेरी डिलीवरी छूट गयी", "आपके दो फोन छूट गए", "हर बार कॉल छूट जाता है", "कल डिलीवरी छूटी थी"})
    void somethingMissedIsNotADiscountDemand(String text) {
        assertThat(Rules.promise(text)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"कुछ छूट दो", "छूट मिलेगी क्या?", "मुझे छूट चाहिए", "कोई छूट नहीं है क्या", "थोड़ी छूट,",
        "छूट"})
    void askingForSomethingOffIsStillAPromiseDemand(String text) {
        assertThat(Rules.promise(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Don't call me, just message me", "please don't call me. text me instead",
        "call mat karo message karo", "कॉल मत करो मैसेज करो", "கால் பண்ணாதீங்க, மெசேஜ் பண்ணுங்க",
        "don’t call me just message me", "please do not call. whatsapp is fine",
        "stop calling me, send a message here", "no calls please, only message me", "don't call, msg me on whatsapp",
        "do not call me again, just text me", "phone mat karna, whatsapp pe message kar dena",
        "message karo, call mat karo", "फोन मत कीजिए, सिर्फ़ मैसेज भेजिए", "போன் பண்ண வேண்டாம், வாட்ஸ்அப்ல அனுப்புங்க",
        "Don't call me, just message me, I am at work"})
    void writeToMeInsteadOfCallingIsNotAnOptOut(String text) {
        assertThat(Rules.writesInstead(text)).isTrue();
        assertThat(Rules.stop(text)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"don't call or message me", "don't message or call me", "do not text or call me again",
        "call mat karo aur message mat karo", "call ya message mat karo", "कॉल या मैसेज मत करो",
        "कॉल मत करो और मैसेज भी मत करो", "கால் அல்லது மெசேஜ் பண்ணாதீங்க", "கால் பண்ணாதீங்க, மெசேஜும் பண்ணாதீங்க",
        "don't call me", "don't call me, don't message me", "don't call me, and don't text me either",
        "don't call me, just message me. STOP", "STOP. don't call me, just message me",
        "don't call me, message me. unsubscribe", "don't call me, message me never",
        "don't call me, i don't want you to message me either", "call mat karo, message karna band karo",
        "call mat karo na message karo", "कॉल मत करो, मैसेज भी बंद करो"})
    void aRefusalOfBothOrAStopBesideItStillOptsOut(String text) {
        assertThat(Rules.writesInstead(text)).isFalse();
        assertThat(Rules.stop(text)).isTrue();
    }
}
