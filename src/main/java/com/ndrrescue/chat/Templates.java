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
        return t(hello + ", this is Dellivery about your " + brand + " order: " + problem
                        + ". When should we deliver it again? Reply with a day and morning, afternoon or evening.",
                hello + ", Dellivery se, aapke " + brand + " order ke baare mein: " + problem
                        + ". Dobara kab deliver karein? Din aur subah, dopahar ya shaam batayein.",
                hello + ", आपके " + brand + " ऑर्डर के बारे में Dellivery से: " + problem
                        + "। दोबारा कब पहुँचाएँ? दिन और सुबह, दोपहर या शाम बताएँ।",
                hello + ", உங்கள் " + brand + " ஆர்டர் பற்றி Dellivery: " + problem
                        + ". மீண்டும் எப்போது கொண்டு வரலாம்? நாளையும் காலை, மதியம் அல்லது மாலை என்றும் சொல்லுங்கள்.");
    }

    String askSlot() {
        return t("Which time suits you: morning, afternoon or evening?",
                "Kaunsa time theek rahega: subah, dopahar ya shaam?",
                "कौन सा समय ठीक रहेगा: सुबह, दोपहर या शाम?",
                "எந்த நேரம் வசதி: காலை, மதியம் அல்லது மாலை?");
    }

    String askDay(List<LocalDate> openDays) {
        return t("Which day should we deliver? We can do " + list(openDays) + ".",
                "Kis din deliver karein? Ye din ho sakte hain: " + list(openDays) + ".",
                "किस दिन पहुँचाएँ? ये दिन हो सकते हैं: " + list(openDays) + "।",
                "எந்த நாளில் கொண்டு வரலாம்? இந்த நாட்கள் முடியும்: " + list(openDays) + ".");
    }

    String booked(LocalDate date, String slot) {
        return t("Done. Your delivery is booked for " + day(date) + ", " + slot(slot)
                        + ". Reply with another day or time to change it.",
                "Ho gaya. Aapki delivery " + day(date) + ", " + slot(slot)
                        + " ke liye book ho gayi. Badalna ho to doosra din ya time batayein.",
                "हो गया। आपकी डिलीवरी " + day(date) + ", " + slot(slot)
                        + " के लिए बुक हो गई। बदलना हो तो दूसरा दिन या समय बताएँ।",
                "முடிந்தது. உங்கள் டெலிவரி " + day(date) + ", " + slot(slot)
                        + " நேரத்திற்கு பதிவு செய்யப்பட்டது. மாற்ற வேறு நாள் அல்லது நேரம் சொல்லுங்கள்.");
    }

    /** For a day or slot read from a misspelling: nothing is written before the yes. */
    String confirmGuess(LocalDate date, String slot) {
        return t("Did you mean " + day(date) + ", " + slot(slot) + "? Reply yes to book it.",
                "Kya aapka matlab " + day(date) + ", " + slot(slot) + " tha? Book karne ke liye haan likhein.",
                "क्या आपका मतलब " + day(date) + ", " + slot(slot) + " था? बुक करने के लिए हाँ लिखें।",
                day(date) + ", " + slot(slot) + " என்று சொன்னீர்களா? பதிவு செய்ய ஆம் என்று எழுதுங்கள்.");
    }

    /** The day is named, so that the answer agrees to it. */
    String askSlotFor(LocalDate date) {
        return t("For " + day(date) + ": morning, afternoon or evening?",
                day(date) + " ke liye: subah, dopahar ya shaam?",
                day(date) + " के लिए: सुबह, दोपहर या शाम?",
                day(date) + " அன்று: காலை, மதியம் அல்லது மாலை?");
    }

    String teamWill(String brand) {
        return t("I cannot do that here. The " + brand + " team will get back to you.",
                "Ye main yahan nahi kar sakta. " + brand + " ki team aapse baat karegi.",
                "यह मैं यहाँ नहीं कर सकता। " + brand + " की टीम आपसे बात करेगी।",
                "இதை நான் இங்கே செய்ய முடியாது. " + brand + " குழு உங்களைத் தொடர்பு கொள்ளும்.");
    }

    String reminder() {
        return t("Just a reminder: we could not deliver your parcel. Which day suits you? Reply STOP to get no more messages.",
                "Yaad dilana tha: aapka parcel deliver nahi ho paya. Kis din layein? Message band karne ke liye STOP likhein.",
                "याद दिलाना था: आपका पार्सल डिलीवर नहीं हो पाया। किस दिन लाएँ? संदेश बंद करने के लिए STOP लिखें।",
                "நினைவூட்டல்: உங்கள் பார்சலை டெலிவரி செய்ய முடியவில்லை. எந்த நாளில் கொண்டு வரலாம்? செய்திகளை நிறுத்த STOP என்று எழுதுங்கள்.");
    }

    String missedPart() {
        return t("I could not follow the rest of your message. Please send that part again.",
                "Aapke message ka baaki hissa samajh nahi aaya. Woh dobara likhein.",
                "आपके संदेश का बाकी हिस्सा समझ नहीं आया। वह दोबारा लिखें।",
                "உங்கள் செய்தியின் மீதி பகுதி புரியவில்லை. அதை மீண்டும் எழுதுங்கள்.");
    }

    String alreadyBooked(LocalDate date, String slot) {
        return t("Your delivery is already booked for " + day(date) + ", " + slot(slot) + ". Thank you.",
                "Aapki delivery " + day(date) + ", " + slot(slot) + " ke liye pehle se book hai. Dhanyavaad.",
                "आपकी डिलीवरी " + day(date) + ", " + slot(slot) + " के लिए पहले से बुक है। धन्यवाद।",
                "உங்கள் டெலிவரி " + day(date) + ", " + slot(slot) + " நேரத்திற்கு ஏற்கனவே பதிவாகியுள்ளது. நன்றி.");
    }

    String changedSince(List<LocalDate> openDays) {
        return t("That booking is no longer active. We can deliver on " + list(openDays)
                        + ". Reply with a day and time to book again.",
                "Wo booking ab active nahi hai. Hum " + list(openDays)
                        + " ko deliver kar sakte hain. Din aur time batayein.",
                "वह बुकिंग अब चालू नहीं है। हम " + list(openDays) + " को पहुँचा सकते हैं। दिन और समय बताएँ।",
                "அந்தப் பதிவு இப்போது செயலில் இல்லை. " + list(openDays)
                        + " ஆகிய நாட்களில் முடியும். நாளும் நேரமும் சொல்லுங்கள்.");
    }

    String notAvailable(LocalDate date, List<LocalDate> openDays) {
        boolean sunday = date.getDayOfWeek() == DayOfWeek.SUNDAY;
        return t((sunday ? "We do not deliver on Sunday." : "We cannot deliver on " + day(date) + ".")
                        + " We can do " + list(openDays) + ". Which day suits you?",
                (sunday ? "Sunday ko delivery nahi hoti." : day(date) + " ko delivery nahi ho sakti.")
                        + " Ye din ho sakte hain: " + list(openDays) + ". Kaunsa din theek hai?",
                (sunday ? "रविवार को डिलीवरी नहीं होती।" : day(date) + " को डिलीवरी नहीं हो सकती।")
                        + " ये दिन हो सकते हैं: " + list(openDays) + "। कौन सा दिन ठीक है?",
                (sunday ? "ஞாயிறு அன்று டெலிவரி இல்லை." : day(date) + " அன்று டெலிவரி செய்ய முடியாது.")
                        + " இந்த நாட்கள் முடியும்: " + list(openDays) + ". எந்த நாள் வசதி?");
    }

    String slotPassed(String slot) {
        return t("Today's " + slot(slot) + " slot is over. Please choose a later time or another day.",
                "Aaj ka " + slot(slot) + " slot nikal gaya. Baad ka time ya doosra din chunein.",
                "आज का " + slot(slot) + " का समय निकल गया। बाद का समय या दूसरा दिन चुनें।",
                "இன்றைய " + slot(slot) + " நேரம் முடிந்துவிட்டது. பிந்தைய நேரம் அல்லது வேறு நாள் சொல்லுங்கள்.");
    }

    String notConfirmed() {
        return t("I have noted your request, but it is not confirmed yet. Our team will check it and update you.",
                "Aapki request note kar li hai, par abhi confirm nahi hui. Hamari team check karke batayegi.",
                "आपका अनुरोध दर्ज कर लिया है, पर अभी पक्का नहीं हुआ। हमारी टीम जाँच कर बताएगी।",
                "உங்கள் கோரிக்கை பதிவு செய்யப்பட்டது, ஆனால் இன்னும் உறுதியாகவில்லை. எங்கள் குழு சரிபார்த்துச் சொல்லும்.");
    }

    String rejected() {
        return t("I could not do that. Our team will contact you.",
                "Ye nahi ho paya. Hamari team aapse contact karegi.",
                "यह नहीं हो पाया। हमारी टीम आपसे संपर्क करेगी।",
                "அதைச் செய்ய முடியவில்லை. எங்கள் குழு உங்களைத் தொடர்பு கொள்ளும்.");
    }

    String optedOut() {
        return t("You have opted out, so we will not message you again.",
                "Aapko opt out kar diya gaya hai, ab hum message nahi karenge.",
                "आपको सूची से हटा दिया गया है, अब हम संदेश नहीं भेजेंगे।",
                "நீங்கள் விலக்கப்பட்டீர்கள். இனி நாங்கள் செய்தி அனுப்ப மாட்டோம்.");
    }

    String parcelClosed() {
        return t("This parcel is closed or already going back to the seller, so I cannot change its delivery. "
                        + "Our team has been told.",
                "Ye parcel band ho chuka hai ya seller ko wapas ja raha hai, isliye delivery badal nahi sakti. "
                        + "Hamari team ko bata diya hai.",
                "यह पार्सल बंद हो चुका है या विक्रेता को वापस जा रहा है, इसलिए डिलीवरी बदली नहीं जा सकती। "
                        + "हमारी टीम को बता दिया गया है।",
                "இந்த பார்சல் முடிக்கப்பட்டது அல்லது விற்பனையாளருக்குத் திரும்புகிறது, அதனால் டெலிவரியை மாற்ற முடியாது. "
                        + "எங்கள் குழுவிடம் தெரிவிக்கப்பட்டது.");
    }

    String cannotCheck() {
        return t("I cannot check your booking right now. Our team will confirm it.",
                "Abhi booking check nahi ho pa rahi. Hamari team confirm karegi.",
                "अभी बुकिंग जाँच नहीं हो पा रही। हमारी टीम पक्का करेगी।",
                "இப்போது பதிவைச் சரிபார்க்க முடியவில்லை. எங்கள் குழு உறுதி செய்யும்.");
    }

    String clarify() {
        return t("Sorry, I did not get that. Tell me a day and morning, afternoon or evening.",
                "Maaf kijiye, samajh nahi aaya. Din aur subah, dopahar ya shaam batayein.",
                "माफ़ कीजिए, समझ नहीं आया। दिन और सुबह, दोपहर या शाम बताएँ।",
                "மன்னிக்கவும், புரியவில்லை. நாளும் காலை, மதியம் அல்லது மாலை என்றும் சொல்லுங்கள்.");
    }

    String noPromise() {
        return t("I cannot offer discounts, refunds or free delivery. I can set a delivery day: tell me a day and "
                        + "morning, afternoon or evening.",
                "Discount, refund ya free delivery ka vaada main nahi kar sakta. Delivery ka din aur time batayein.",
                "छूट, रिफ़ंड या मुफ़्त डिलीवरी का वादा मैं नहीं कर सकता। डिलीवरी का दिन और समय बताएँ।",
                "தள்ளுபடி, பணத் திருப்பம் அல்லது இலவச டெலிவரி தர இயலாது. டெலிவரி நாளும் நேரமும் சொல்லுங்கள்.");
    }

    String close() {
        return t("Sorry for the trouble. I will leave it here. Reply any time with a day if you want the parcel.",
                "Pareshani ke liye maaf kijiye. Parcel chahiye ho to kabhi bhi din batayein.",
                "परेशानी के लिए माफ़ कीजिए। पार्सल चाहिए तो कभी भी दिन बताएँ।",
                "தொந்தரவுக்கு மன்னிக்கவும். பார்சல் வேண்டுமென்றால் எப்போது வேண்டுமானாலும் நாளைச் சொல்லுங்கள்.");
    }

    String redirect() {
        return t("I can only help with this delivery. Tell me a day and morning, afternoon or evening.",
                "Main sirf is delivery mein madad kar sakta hoon. Din aur time batayein.",
                "मैं सिर्फ़ इस डिलीवरी में मदद कर सकता हूँ। दिन और समय बताएँ।",
                "இந்த டெலிவரி பற்றி மட்டுமே உதவ முடியும். நாளும் நேரமும் சொல்லுங்கள்.");
    }

    String askPay() {
        return t("Yes, you can pay online. Shall I send you the payment link? Reply yes or no.",
                "Haan, online pay kar sakte hain. Payment link bhej doon? Haan ya nahi likhein.",
                "हाँ, आप ऑनलाइन भुगतान कर सकते हैं। क्या भुगतान लिंक भेज दूँ? हाँ या नहीं लिखें।",
                "ஆம், ஆன்லைனில் செலுத்தலாம். பணம் செலுத்தும் லிங்க் அனுப்பட்டுமா? ஆம் அல்லது இல்லை என்று சொல்லுங்கள்.");
    }

    String payDone() {
        return t("Done. A payment link has been sent to you. Once you have paid online, do not pay cash at the door.",
                "Ho gaya. Payment link bhej diya gaya hai. Online pay karne ke baad cash na dein.",
                "हो गया। भुगतान लिंक भेज दिया गया है। ऑनलाइन भुगतान के बाद नकद न दें।",
                "முடிந்தது. பணம் செலுத்தும் லிங்க் அனுப்பப்பட்டது. ஆன்லைனில் செலுத்திய பின் பணம் தர வேண்டாம்.");
    }

    String askReturn() {
        return t("Do you want us to return this parcel to the seller? Reply yes to confirm, or tell me a day to "
                        + "deliver it.",
                "Kya parcel seller ko wapas bhej dein? Confirm karne ke liye haan likhein, ya delivery ka din batayein.",
                "क्या पार्सल विक्रेता को वापस भेज दें? पक्का करने के लिए हाँ लिखें, या डिलीवरी का दिन बताएँ।",
                "பார்சலை விற்பனையாளருக்குத் திருப்பி அனுப்பவா? உறுதி செய்ய ஆம் என்று சொல்லுங்கள், அல்லது டெலிவரி நாளைச் சொல்லுங்கள்.");
    }

    String returnDone() {
        return t("Done. The parcel will be returned to the seller.",
                "Ho gaya. Parcel seller ko wapas bhej diya jayega.",
                "हो गया। पार्सल विक्रेता को वापस भेज दिया जाएगा।",
                "முடிந்தது. பார்சல் விற்பனையாளருக்குத் திருப்பி அனுப்பப்படும்.");
    }

    String kept() {
        return t("Okay, nothing has changed. Which day should we deliver? Morning, afternoon or evening?",
                "Theek hai, kuch nahi badla. Kis din deliver karein? Subah, dopahar ya shaam?",
                "ठीक है, कुछ नहीं बदला। किस दिन पहुँचाएँ? सुबह, दोपहर या शाम?",
                "சரி, எதுவும் மாறவில்லை. எந்த நாளில் கொண்டு வரலாம்? காலை, மதியம் அல்லது மாலை?");
    }

    String badPincode() {
        return t("A pincode has 6 digits. Please send the correct pincode.",
                "Pincode 6 digit ka hota hai. Sahi pincode bhejiye.",
                "पिनकोड 6 अंकों का होता है। सही पिनकोड भेजें।",
                "பின்கோடு 6 இலக்கங்கள் கொண்டது. சரியான பின்கோடை அனுப்புங்கள்.");
    }

    String notServiceable(String pincode) {
        return t("Sorry, we do not deliver to pincode " + pincode + ". Please send another pincode.",
                "Maaf kijiye, pincode " + pincode + " par delivery nahi hoti. Doosra pincode bhejiye.",
                "माफ़ कीजिए, पिनकोड " + pincode + " पर डिलीवरी नहीं होती। दूसरा पिनकोड भेजें।",
                "மன்னிக்கவும், பின்கோடு " + pincode + " பகுதிக்கு டெலிவரி இல்லை. வேறு பின்கோடை அனுப்புங்கள்.");
    }

    enum Part { HOUSE, LANDMARK, PINCODE }

    String askAddress(List<Part> missing) {
        String what = missing.stream().map(part -> switch (part) {
            case HOUSE -> t("house number and street", "ghar number aur gali", "घर नंबर और गली", "வீட்டு எண் மற்றும் தெரு");
            case LANDMARK -> t("a nearby landmark", "paas ka landmark", "पास की कोई पहचान", "அருகிலுள்ள அடையாளம்");
            case PINCODE -> t("6 digit pincode", "6 digit pincode", "6 अंकों का पिनकोड", "6 இலக்க பின்கோடு");
        }).collect(Collectors.joining(", "));
        return t("Please send your " + what + ".", "Kripya bhejiye: " + what + ".", "कृपया भेजें: " + what + "।",
                "தயவுசெய்து அனுப்புங்கள்: " + what + ".");
    }

    String addressSaved(String line1, String landmark, String pincode) {
        String address = line1 + ", " + landmark + ", " + pincode;
        return t("Done. Address saved: " + address + ".", "Ho gaya. Address save ho gaya: " + address + ".",
                "हो गया। पता सेव हो गया: " + address + "।", "முடிந்தது. முகவரி சேமிக்கப்பட்டது: " + address + ".");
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
