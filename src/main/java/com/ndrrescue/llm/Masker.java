package com.ndrrescue.llm;

import java.util.regex.Pattern;

/** Legal: no phone numbers or addresses may reach a third-party model. */
public final class Masker {

    private static final Pattern EMAIL = Pattern.compile("\\S+@\\S+");
    /** Runs of four or more digits, also when spaced or dashed: phones, pincodes, order ids. */
    private static final Pattern NUMBER = Pattern.compile("\\+?\\d([\\s\\-]?\\d){3,}", Pattern.UNICODE_CHARACTER_CLASS);
    /** Words that suggest part of an address. Such a message is not sent at all. */
    private static final Pattern ADDRESS = Pattern.compile(
            "(?i)\\b(address|flat|house|plot|door|floor|street|road|lane|nagar|colony|sector|apartments?|society|"
                    + "building|tower|block|landmark|near|opposite|behind|beside|pin ?code|gali|mohalla|ghar number|"
                    + "paas|peeche|bagal|samne|rd|marg|main road|cross|enclave|vihar|chowk|market|village|post)\\b|nagar\\b|puram\\b|"
                    + "घर|सड़क|मार्ग|नगर|कॉलोनी|चौक|गांव|வீடு|வீட்டு|சாலை|நகர்|புரம்|पता|गली|मोहल्ला|मकान|के पास|के पीछे|के सामने|முகவரி|தெரு|அருகில்|அருகே|பின்னால்|எதிரில்|எதிரே|பக்கத்தில்|பக்கத்துல|அருகில|எதிர்ல|எதிரில|के बगल|के नज़दीक|के करीब|के पास|पास में|मंदिर|निवास|பின்புறம்|கோவில்|இல்லம்|ke bagal|ke nazdeek|mandir|temple|nivas|layout|घर|अट्रेस|அட்ரஸ்");
    private static final Pattern DIGIT = Pattern.compile("\\p{Nd}");
    private static final Pattern PINCODE = Pattern.compile("(?<!\\d)\\d{6}(?!\\d)", Pattern.UNICODE_CHARACTER_CLASS);
    private static final int MAX = 400;

    private Masker() {
    }

    /**
     * True if the message must not leave this server: it has a digit (phone, house number, pincode) or a
     * word used in addresses. A word list cannot catch every address, so ADDRESS_ISSUE chats are never
     * sent either.
     */
    public static boolean holdBack(String text) {
        return DIGIT.matcher(text).find() || ADDRESS.matcher(text).find();
    }

    /** For screens shown to people who may not see where a customer lives. */
    public static boolean looksLikeAddress(String text) {
        return ADDRESS.matcher(text).find() || PINCODE.matcher(text).find();
    }

    public static String mask(String text) {
        String masked = NUMBER.matcher(EMAIL.matcher(text).replaceAll("[email]")).replaceAll("[number]");
        return masked.length() <= MAX ? masked : masked.substring(0, MAX);
    }
}
