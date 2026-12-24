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
                    + "paas|peeche|samne)\\b|पता|गली|मोहल्ला|मकान|के पास|के पीछे|के सामने|முகவரி|தெரு|அருகில்|அருகே|பின்னால்");
    private static final int MAX = 400;

    private Masker() {
    }

    public static boolean looksLikeAddress(String text) {
        return ADDRESS.matcher(text).find();
    }

    public static String mask(String text) {
        String masked = NUMBER.matcher(EMAIL.matcher(text).replaceAll("[email]")).replaceAll("[number]");
        return masked.length() <= MAX ? masked : masked.substring(0, MAX);
    }
}
