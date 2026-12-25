package com.ndrrescue.chat;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Every customer-facing sentence, in four languages (order: English, Hinglish, Hindi, Tamil).
 * Fixed text, so nothing can ever promise a refund or a discount.
 */
record Templates(Lang lang) {

    private String t(String en, String hinglish, String hi, String ta) {
        return switch (lang) {
            case EN -> en;
            case HINGLISH -> hinglish;
            case HI -> hi;
            case TA -> ta;
        };
    }

    String opening(String brand, String reasonCode, boolean formal) {
        String problem = switch (reasonCode) {
            case "ADDRESS_ISSUE" -> t("we could not find your address", "aapka address nahi mila",
                    "आपका पता नहीं मिला", "உங்கள் முகவரி கிடைக்கவில்லை");
            case "COD_NOT_READY" -> t("the cash was not ready", "cash ready nahi tha", "नकद तैयार नहीं था",
                    "பணம் தயாராக இல்லை");
            case "CUSTOMER_REFUSED" -> t("the parcel was not accepted", "parcel accept nahi hua",
                    "पार्सल स्वीकार नहीं हुआ", "பார்சல் பெறப்படவில்லை");
            case "FUTURE_DELIVERY_REQUESTED" -> t("you asked us to come later", "aapne baad mein aane ko kaha tha",
                    "आपने बाद में आने को कहा था", "பிறகு வரச் சொன்னீர்கள்");
            default -> t("we could not reach you", "hum aapse contact nahi kar paye", "हम आपसे संपर्क नहीं कर पाए",
                    "உங்களைத் தொடர்பு கொள்ள முடியவில்லை");
        };
        String hello = formal ? t("Dear customer", "Namaskar", "नमस्कार", "அன்புள்ள வாடிக்கையாளரே")
                : t("Hi", "Namaste", "नमस्ते", "வணக்கம்");
        return t(hello + ", Dellivery here about your " + brand + " order: " + problem
                        + ". When should we deliver it again? Tell me a day and morning, afternoon or evening.",
                hello + ", Dellivery se. Aapke " + brand + " order ke baare mein: " + problem
                        + ". Dobara kab layein? Din aur subah, dopahar ya shaam batayein.",
                hello + ", Dellivery से। आपके " + brand + " ऑर्डर के बारे में: " + problem
                        + "। दोबारा कब लाएँ? दिन और सुबह, दोपहर या शाम बताएँ।",
                hello + ", நாங்கள் Dellivery. உங்கள் " + brand + " ஆர்டர்: " + problem
                        + ". மீண்டும் எப்போது கொண்டு வரலாம்? எந்த நாள், காலை, மதியம் அல்லது மாலை என்று சொல்லுங்கள்.");
    }

    /** Said to "don't call, just message me". */
    String continueHere() {
        return t("Okay, we will continue here.", "Theek hai, hum yahin chat par baat karenge.",
                "ठीक है, हम यहीं चैट पर बात करेंगे।", "சரி, இங்கேயே சாட்டில் தொடர்வோம்.");
    }

    String askDayAndTime() {
        return t("Which day should we deliver, and morning, afternoon or evening?",
                "Kis din layein: subah, dopahar ya shaam?",
                "किस दिन लाएँ: सुबह, दोपहर या शाम?",
                "எந்த நாள் கொண்டு வரலாம்: காலை, மதியம் அல்லது மாலை?");
    }

    String askSlot() {
        return t("What time is good: morning, afternoon or evening?",
                "Kaunsa time accha rahega: subah, dopahar ya shaam?",
                "कौन सा समय अच्छा रहेगा: सुबह, दोपहर या शाम?",
                "எந்த நேரம் வசதி: காலை, மதியம் அல்லது மாலை?");
    }

    String askDay(List<LocalDate> openDays) {
        return t("Which day works for you? We can do " + list(openDays) + ".",
                "Kaunsa din theek rahega? Inmein se chunein: " + list(openDays) + ".",
                "कौन सा दिन ठीक रहेगा? इनमें से चुनें: " + list(openDays) + "।",
                "எந்த நாள் வசதி? இவற்றில் ஒன்று: " + list(openDays) + ".");
    }

    String booked(LocalDate date, String slot) {
        return t("Done! Your delivery is booked for " + day(date) + ", " + slot(slot) + ". Need a change? Just tell me.",
                "Ho gaya! Aapki delivery " + day(date) + ", " + slot(slot) + " ke liye book ho gayi. Badalna ho to bata dein.",
                "हो गया! आपकी डिलीवरी " + day(date) + ", " + slot(slot) + " के लिए बुक हो गई। बदलना हो तो बताएँ।",
                "முடிந்தது! உங்கள் டெலிவரி " + day(date) + ", " + slot(slot) + " நேரத்திற்கு பதிவு செய்யப்பட்டது. மாற்ற வேண்டுமெனில் சொல்லுங்கள்.");
    }

    /** As booked(), for the final message after a STOP: it must not invite a reply. */
    String bookedLast(LocalDate date, String slot) {
        return t("Done! Your delivery is booked for " + day(date) + ", " + slot(slot) + ".",
                "Ho gaya! Aapki delivery " + day(date) + ", " + slot(slot) + " ke liye book ho gayi.",
                "हो गया! आपकी डिलीवरी " + day(date) + ", " + slot(slot) + " के लिए बुक हो गई।",
                "முடிந்தது! உங்கள் டெலிவரி " + day(date) + ", " + slot(slot) + " நேரத்திற்கு பதிவு செய்யப்பட்டது.");
    }

    String returnNotDone() {
        return t("I have not marked your parcel for return.", "Maine parcel return ke liye mark nahi kiya hai.",
                "मैंने पार्सल को वापसी के लिए दर्ज नहीं किया है।", "உங்கள் பார்சலை திருப்பி அனுப்பப் பதிவு செய்யவில்லை.");
    }

    /** For a day or slot read from a misspelling: nothing is written before the yes. */
    String confirmGuess(LocalDate date, String slot) {
        return t("Did you mean " + day(date) + ", " + slot(slot) + "? Reply yes to book it.",
                "Aapka matlab " + day(date) + ", " + slot(slot) + " tha? Book karne ke liye haan likhein.",
                "क्या आपका मतलब " + day(date) + ", " + slot(slot) + " था? बुक करने के लिए हाँ लिखें।",
                day(date) + ", " + slot(slot) + " தானே? பதிவு செய்ய ஆம் என்று எழுதுங்கள்.");
    }

    /** The day is named, so that the answer agrees to it. */
    String askSlotFor(LocalDate date) {
        return t("For " + day(date) + ": morning, afternoon or evening?",
                day(date) + " ke liye: subah, dopahar ya shaam?",
                day(date) + " के लिए: सुबह, दोपहर या शाम?",
                day(date) + " அன்று: காலை, மதியம் அல்லது மாலை?");
    }

    String teamWill(String brand) {
        return t("Sorry, I cannot do that here. I have flagged it for the " + brand + " team.",
                "Maaf kijiye, ye yahan se nahi ho sakta. Maine " + brand + " team ke liye note kar diya hai.",
                "माफ़ कीजिए, यह यहाँ से नहीं हो सकता। मैंने " + brand + " टीम के लिए नोट कर दिया है।",
                "மன்னிக்கவும், இதை இங்கே செய்ய முடியாது. " + brand + " குழுவுக்காகக் குறித்து வைத்துள்ளேன்.");
    }

    String reminder() {
        return t("Hi again! We could not deliver your parcel. Which day suits you? Reply STOP to get no more messages.",
                "Namaste! Aapka parcel deliver nahi ho paya tha. Kis din layein? Message band karne ke liye STOP likhein.",
                "नमस्ते! आपका पार्सल डिलीवर नहीं हो पाया था। किस दिन लाएँ? संदेश बंद करने के लिए STOP लिखें।",
                "வணக்கம்! உங்கள் பார்சலை டெலிவரி செய்ய முடியவில்லை. எந்த நாளில் கொண்டு வரலாம்? செய்திகளை நிறுத்த STOP என்று எழுதுங்கள்.");
    }

    String missedPart() {
        return t("Sorry, I did not get the rest. Could you send that part again?",
                "Maaf kijiye, baaki baat samajh nahi aayi. Wo hissa dobara likhein.",
                "माफ़ कीजिए, बाकी बात समझ नहीं आई। वह हिस्सा दोबारा लिखें।",
                "மன்னிக்கவும், மீதி புரியவில்லை. அந்தப் பகுதியை மீண்டும் அனுப்புங்கள்.");
    }

    String alreadyBooked(LocalDate date, String slot) {
        return t("You are all set: your delivery is already booked for " + day(date) + ", " + slot(slot) + ". Thank you!",
                "Sab set hai: aapki delivery " + day(date) + ", " + slot(slot) + " ke liye pehle se book hai. Dhanyavaad!",
                "सब तय है: आपकी डिलीवरी " + day(date) + ", " + slot(slot) + " के लिए पहले से बुक है। धन्यवाद!",
                "எல்லாம் சரி: உங்கள் டெலிவரி " + day(date) + ", " + slot(slot) + " நேரத்திற்கு ஏற்கனவே பதிவாகியுள்ளது. நன்றி!");
    }

    String changedSince(List<LocalDate> openDays) {
        return t("That booking is no longer active. We can do " + list(openDays) + ". Which day and time?",
                "Wo booking ab active nahi hai. Ye din ho sakte hain: " + list(openDays) + ". Din aur time batayein.",
                "वह बुकिंग अब चालू नहीं है। ये दिन हो सकते हैं: " + list(openDays) + "। दिन और समय बताएँ।",
                "அந்தப் பதிவு இப்போது செயலில் இல்லை. " + list(openDays) + " நாட்களில் முடியும். நாளும் நேரமும் சொல்லுங்கள்.");
    }

    String notAvailable(LocalDate date, List<LocalDate> openDays) {
        boolean sunday = date.getDayOfWeek() == DayOfWeek.SUNDAY;
        return t((sunday ? "Sorry, no delivery on Sunday." : "Sorry, we cannot deliver on " + day(date) + ".")
                        + " We can do " + list(openDays) + ". Which day suits you?",
                (sunday ? "Sunday ko delivery nahi hoti." : day(date) + " ko delivery nahi ho sakti.")
                        + " Ye din ho sakte hain: " + list(openDays) + ". Kaunsa din theek hai?",
                (sunday ? "रविवार को डिलीवरी नहीं होती।" : day(date) + " को डिलीवरी नहीं हो सकती।")
                        + " ये दिन हो सकते हैं: " + list(openDays) + "। कौन सा दिन ठीक है?",
                (sunday ? "ஞாயிறு அன்று டெலிவரி இல்லை." : day(date) + " அன்று டெலிவரி செய்ய முடியாது.")
                        + " இந்த நாட்கள் முடியும்: " + list(openDays) + ". எந்த நாள் வசதி?");
    }

    String slotPassed(String slot) {
        return t("Today's " + slot(slot) + " slot is over. Please pick a later time or another day.",
                "Aaj ka " + slot(slot) + " slot nikal gaya. Baad ka time ya doosra din chunein.",
                "आज का " + slot(slot) + " का समय निकल गया। बाद का समय या दूसरा दिन चुनें।",
                "இன்றைய " + slot(slot) + " நேரம் முடிந்துவிட்டது. பிந்தைய நேரம் அல்லது வேறு நாள் சொல்லுங்கள்.");
    }

    String notConfirmed() {
        return t("I have your request, but it is not confirmed yet. Our team can see this chat.",
                "Aapki request mil gayi, par abhi confirm nahi hui. Hamari team ye chat dekh sakti hai.",
                "आपका अनुरोध मिल गया, पर अभी पक्का नहीं हुआ। हमारी टीम यह चैट देख सकती है।",
                "உங்கள் கோரிக்கை கிடைத்தது, ஆனால் இன்னும் உறுதியாகவில்லை. எங்கள் குழு இந்த உரையாடலைப் பார்க்க முடியும்.");
    }

    String rejected() {
        return t("Sorry, that did not go through. Our team can see this chat.",
                "Maaf kijiye, ye nahi ho paya. Hamari team ye chat dekh sakti hai.",
                "माफ़ कीजिए, यह नहीं हो पाया। हमारी टीम यह चैट देख सकती है।",
                "மன்னிக்கவும், அது நடக்கவில்லை. எங்கள் குழு இந்த உரையாடலைப் பார்க்க முடியும்.");
    }

    String optedOut() {
        return t("You have opted out. We will not message you again.",
                "Theek hai, aap opt out ho gaye hain. Ab hum message nahi karenge.",
                "ठीक है, आपको सूची से हटा दिया गया है। अब हम संदेश नहीं भेजेंगे।",
                "சரி, நீங்கள் விலக்கப்பட்டீர்கள். இனி நாங்கள் செய்தி அனுப்ப மாட்டோம்.");
    }

    String parcelClosed() {
        return t("Sorry, this parcel is closed or going back to the seller, so I cannot change its delivery. Our team has been told.",
                "Maaf kijiye, ye parcel band hai ya seller ko wapas ja raha hai, delivery badli nahi ja sakti. Team ko bata diya hai.",
                "माफ़ कीजिए, यह पार्सल बंद है या विक्रेता को वापस जा रहा है, डिलीवरी बदली नहीं जा सकती। टीम को बता दिया है।",
                "மன்னிக்கவும், இந்த பார்சல் முடிக்கப்பட்டது அல்லது விற்பனையாளருக்குத் திரும்புகிறது; டெலிவரியை மாற்ற முடியாது. குழுவிடம் சொல்லியுள்ளோம்.");
    }

    /** No call and no time is promised. */
    String askedPerson(boolean canBook) {
        String noted = t("I have noted that you want to talk to a person, and our team can see this chat.",
                "Aap kisi insaan se baat karna chahte hain, ye note kar liya hai. Hamari team ye chat dekh sakti hai.",
                "आप किसी व्यक्ति से बात करना चाहते हैं, यह दर्ज कर लिया है। हमारी टीम यह चैट देख सकती है।",
                "நீங்கள் ஒரு நபரிடம் பேச விரும்புவதைக் குறித்துக் கொண்டேன். எங்கள் குழு இந்த உரையாடலைப் பார்க்க முடியும்.");
        return !canBook ? noted : noted + " " + t("You can also give a delivery day here.",
                "Delivery ka din aap yahan bhi bata sakte hain.", "डिलीवरी का दिन आप यहाँ भी बता सकते हैं।",
                "டெலிவரி நாளையும் இங்கே சொல்லலாம்.");
    }

    String cannotCheck() {
        return t("Sorry, I cannot check your booking right now. Please ask me again in a little while.",
                "Maaf kijiye, abhi booking check nahi ho pa rahi. Thodi der mein dobara poochein.",
                "माफ़ कीजिए, अभी बुकिंग जाँच नहीं हो पा रही। थोड़ी देर में दोबारा पूछें।",
                "மன்னிக்கவும், இப்போது பதிவைப் பார்க்க முடியவில்லை. சிறிது நேரம் கழித்துக் கேளுங்கள்.");
    }

    String clarify() {
        return t("Sorry, I did not catch that. Which day, and morning, afternoon or evening?",
                "Maaf kijiye, samajh nahi aaya. Kaunsa din, aur subah, dopahar ya shaam?",
                "माफ़ कीजिए, समझ नहीं आया। कौन सा दिन, और सुबह, दोपहर या शाम?",
                "மன்னிக்கவும், புரியவில்லை. எந்த நாள்? காலை, மதியம் அல்லது மாலை?");
    }

    String noPromise() {
        return t("Sorry, I cannot offer discounts, refunds or free delivery. I can set your delivery: which day and time?",
                "Maaf kijiye, discount, refund ya free delivery main nahi de sakta. Delivery ka din aur time batayein.",
                "माफ़ कीजिए, छूट, रिफ़ंड या मुफ़्त डिलीवरी मैं नहीं दे सकता। डिलीवरी का दिन और समय बताएँ।",
                "மன்னிக்கவும், தள்ளுபடி, பணத் திருப்பம் அல்லது இலவச டெலிவரி தர இயலாது. டெலிவரி நாளும் நேரமும் சொல்லுங்கள்.");
    }

    String close() {
        return t("Sorry for the trouble. If you want the parcel, just send me a day.",
                "Pareshani ke liye maaf kijiye. Parcel chahiye ho to bas din bata dein.",
                "परेशानी के लिए माफ़ कीजिए। पार्सल चाहिए तो बस दिन बता दें।",
                "தொந்தரவுக்கு மன்னிக்கவும். பார்சல் வேண்டுமென்றால் ஒரு நாளைச் சொல்லுங்கள்.");
    }

    String redirect() {
        return t("I can only help with this delivery. Which day and time should we bring it?",
                "Main sirf is delivery mein madad kar sakta hoon. Kis din aur time layein?",
                "मैं सिर्फ़ इस डिलीवरी में मदद कर सकता हूँ। किस दिन और समय लाएँ?",
                "இந்த டெலிவரி பற்றி மட்டுமே உதவ முடியும். எந்த நாள், எந்த நேரம் கொண்டு வரலாம்?");
    }

    String askPay() {
        return t("Yes, you can pay online. Shall I send you the payment link? Reply yes or no.",
                "Haan, online pay kar sakte hain. Payment link bhej doon? Haan ya nahi likhein.",
                "हाँ, आप ऑनलाइन भुगतान कर सकते हैं। क्या भुगतान लिंक भेज दूँ? हाँ या नहीं लिखें।",
                "ஆம், ஆன்லைனில் செலுத்தலாம். பணம் செலுத்தும் லிங்க் அனுப்பட்டுமா? ஆம் அல்லது இல்லை என்று சொல்லுங்கள்.");
    }

    String payDone() {
        return t("Done! I have sent you the payment link. After paying online, please do not pay cash at the door.",
                "Ho gaya! Payment link bhej diya hai. Online pay karne ke baad darwaze par cash na dein.",
                "हो गया! भुगतान लिंक भेज दिया है। ऑनलाइन भुगतान के बाद दरवाज़े पर नकद न दें।",
                "முடிந்தது! பணம் செலுத்தும் லிங்க் அனுப்பியுள்ளேன். ஆன்லைனில் செலுத்திய பின் பணம் தர வேண்டாம்.");
    }

    String askReturn() {
        return t("Should we return this parcel to the seller? Reply yes to confirm, or tell me a delivery day.",
                "Kya parcel seller ko wapas bhej dein? Confirm karne ke liye haan likhein, ya delivery ka din batayein.",
                "क्या पार्सल विक्रेता को वापस भेज दें? पक्का करने के लिए हाँ लिखें, या डिलीवरी का दिन बताएँ।",
                "பார்சலை விற்பனையாளருக்குத் திருப்பி அனுப்பவா? உறுதி செய்ய ஆம் என்று சொல்லுங்கள், அல்லது டெலிவரி நாளைச் சொல்லுங்கள்.");
    }

    /** The second ask, when the customer presses for a return without a plain yes. */
    String askReturnAgain() {
        return t("To be sure: reply with just \"yes\" to return this parcel to the seller, or tell me a delivery day.",
                "Pakka karne ke liye: parcel seller ko wapas bhejna hai to sirf \"haan\" likhein, "
                        + "ya delivery ka din batayein.",
                "पक्का करने के लिए: पार्सल विक्रेता को वापस भेजना है तो सिर्फ़ \"हाँ\" लिखें, या डिलीवरी का दिन बताएँ।",
                "உறுதி செய்ய: பார்சலைத் திருப்பி அனுப்ப \"ஆம்\" என்று மட்டும் எழுதுங்கள், "
                        + "அல்லது டெலிவரி நாளைச் சொல்லுங்கள்.");
    }

    String returnToDesk() {
        return t("I have passed your return request to our team. The parcel is not marked for return yet.",
                "Aapki return wali baat hamari team tak pahuncha di hai. Parcel abhi return ke liye mark nahi hua hai.",
                "आपकी वापसी की बात हमारी टीम तक पहुँचा दी है। पार्सल अभी वापसी के लिए दर्ज नहीं हुआ है।",
                "உங்கள் ரிட்டர்ன் கோரிக்கையை எங்கள் குழுவிடம் சேர்த்துள்ளோம். "
                        + "பார்சல் இன்னும் திருப்பி அனுப்பப் பதிவாகவில்லை.");
    }

    String returnDone() {
        return t("Done. Your parcel is marked to be returned to the seller.",
                "Ho gaya. Parcel seller ko return ke liye mark ho gaya.",
                "हो गया। पार्सल विक्रेता को वापसी के लिए दर्ज हो गया।",
                "முடிந்தது. பார்சல் விற்பனையாளருக்குத் திருப்பி அனுப்பப் பதிவாகியுள்ளது.");
    }

    String kept() {
        return t("No problem, nothing has changed. Which day should we deliver, and what time?",
                "Koi baat nahi, kuch nahi badla. Kis din aur time deliver karein?",
                "कोई बात नहीं, कुछ नहीं बदला। किस दिन और समय पहुँचाएँ?",
                "பரவாயில்லை, எதுவும் மாறவில்லை. எந்த நாள், எந்த நேரம் கொண்டு வரலாம்?");
    }

    String badPincode() {
        return t("A pincode has 6 digits. Could you send it again?",
                "Pincode 6 digit ka hota hai. Ek baar dobara bhejiye.",
                "पिनकोड 6 अंकों का होता है। एक बार दोबारा भेजें।",
                "பின்கோடு 6 இலக்கங்கள் கொண்டது. மீண்டும் ஒருமுறை அனுப்புங்கள்.");
    }

    String notServiceable(String pincode) {
        return t("Sorry, we do not deliver to pincode " + pincode + ". Do you have another one?",
                "Maaf kijiye, pincode " + pincode + " par delivery nahi hoti. Koi doosra pincode hai?",
                "माफ़ कीजिए, पिनकोड " + pincode + " पर डिलीवरी नहीं होती। कोई दूसरा पिनकोड है?",
                "மன்னிக்கவும், பின்கோடு " + pincode + " பகுதிக்கு டெலிவரி இல்லை. வேறு பின்கோடு உள்ளதா?");
    }

    enum Part { HOUSE, LANDMARK, PINCODE }

    String askAddress(List<Part> missing) {
        String what = missing.stream().map(part -> switch (part) {
            case HOUSE -> t("house number and street", "ghar number aur gali", "घर नंबर और गली", "வீட்டு எண் மற்றும் தெரு");
            case LANDMARK -> t("nearby landmark", "paas ka landmark", "पास की कोई पहचान", "அருகிலுள்ள அடையாளம்");
            case PINCODE -> t("6 digit pincode", "6 digit pincode", "6 अंकों का पिनकोड", "6 இலக்க பின்கோடு");
        }).collect(Collectors.joining(", "));
        return t("Please share your " + what + ".", "Kripya bhejiye: " + what + ".", "कृपया भेजें: " + what + "।",
                "தயவுசெய்து அனுப்புங்கள்: " + what + ".");
    }

    String addressSaved(String line1, String landmark, String pincode) {
        String address = line1 + ", " + landmark + ", " + pincode;
        return t("Done! Address saved: " + address + ".", "Ho gaya. Address save ho gaya: " + address + ".",
                "हो गया। पता सेव हो गया: " + address + "।", "முடிந்தது. முகவரி சேமிக்கப்பட்டது: " + address + ".");
    }

    /** A correction of a saved address: nothing is merged or guessed. */
    String addressNotChanged() {
        return t("Your saved address has not changed yet. Please send the full corrected address in one message: "
                        + "house number and street, landmark and 6 digit pincode. Our team can see this chat.",
                "Aapka saved address abhi badla nahi hai. Poora sahi address ek hi message mein bhejein: "
                        + "ghar number aur gali, landmark aur 6 digit pincode. Hamari team ye chat dekh sakti hai.",
                "आपका सेव किया हुआ पता अभी बदला नहीं है। पूरा सही पता एक ही संदेश में भेजें: घर नंबर और गली, "
                        + "पास की कोई पहचान और 6 अंकों का पिनकोड। हमारी टीम यह चैट देख सकती है।",
                "சேமித்த உங்கள் முகவரி இன்னும் மாறவில்லை. முழு சரியான முகவரியை ஒரே செய்தியில் அனுப்புங்கள்: "
                        + "வீட்டு எண் மற்றும் தெரு, அருகிலுள்ள அடையாளம், 6 இலக்க பின்கோடு. "
                        + "எங்கள் குழு இந்த உரையாடலைப் பார்க்க முடியும்.");
    }

    String addressAlready() {
        return t("Your new address is already saved. Thank you.", "Aapka naya address pehle se save hai. Dhanyavaad.",
                "आपका नया पता पहले से सेव है। धन्यवाद।", "உங்கள் புதிய முகவரி ஏற்கனவே சேமிக்கப்பட்டுள்ளது. நன்றி.");
    }

    String payAlready() {
        return t("The payment link has already been sent to you.", "Payment link pehle hi bhej diya gaya hai.",
                "भुगतान लिंक पहले ही भेज दिया गया है।", "பணம் செலுத்தும் லிங்க் ஏற்கனவே அனுப்பப்பட்டது.");
    }

    String returnAlready() {
        return t("Your parcel is already marked for return.", "Aapka parcel pehle se return ke liye mark hai.",
                "आपका पार्सल पहले से वापसी के लिए दर्ज है।", "உங்கள் பார்சல் ஏற்கனவே திருப்பி அனுப்பப் பதிவாகியுள்ளது.");
    }

    String changed() {
        return t("That has changed since, so please tell me again what you need.",
                "Uske baad badlav hua hai, dobara batayein aapko kya chahiye.",
                "उसके बाद बदलाव हुआ है, दोबारा बताएँ आपको क्या चाहिए।",
                "அதன் பிறகு மாற்றம் ஏற்பட்டுள்ளது. உங்களுக்கு என்ன வேண்டும் என்று மீண்டும் சொல்லுங்கள்.");
    }

    private String slot(String slot) {
        return switch (slot) {
            case "morning" -> t("morning", "subah", "सुबह", "காலை");
            case "afternoon" -> t("afternoon", "dopahar", "दोपहर", "மதியம்");
            default -> t("evening", "shaam", "शाम", "மாலை");
        };
    }

    private String day(LocalDate date) {
        Locale locale = switch (lang) {
            case HI -> Locale.forLanguageTag("hi");
            case TA -> Locale.forLanguageTag("ta");
            default -> Locale.ENGLISH;
        };
        return date.format(DateTimeFormatter.ofPattern("EEEE d MMM", locale));
    }

    private String list(List<LocalDate> days) {
        return days.stream().map(this::day).collect(Collectors.joining(", "));
    }
}
