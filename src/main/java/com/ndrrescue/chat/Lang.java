package com.ndrrescue.chat;

import java.util.Optional;
import java.util.regex.Pattern;

/** The four languages customers write in. */
enum Lang {
    EN, HINGLISH, HI, TA;

    private static final Pattern TAMIL = Pattern.compile("\\p{IsTamil}");
    private static final Pattern DEVANAGARI = Pattern.compile("\\p{IsDevanagari}");
    private static final Pattern HINGLISH_WORDS = Pattern.compile("(?i)\\b(hai|nahi|nahin|kal|parso|aaj|haan|karo|"
            + "kijiye|bhej|chahiye|mein|kya|bhaiya|theek|thik|subah|dopahar|shaam|paas|galat|abhi|hoon|sakta|sakti|"
            + "mera|mujhe|mat|wapas|lunga|"
            + "bhejo|bhejna|agle|mahine|tarikh|aana|aao|dena|karna|karunga|karungi|ko|jao|jana|jaana|baje)\\b");
    private static final Pattern ENGLISH_WORDS = Pattern.compile("(?i)\\b(the|is|please|deliver|delivery|tomorrow|"
            + "today|address|pay|return|cancel|can|want|it|my|i|come|next|month|sunday|monday|tuesday|wednesday|"
            + "thursday|friday|saturday|give|you)\\b");

    /** Empty when the message does not say ("STOP", "ok", a pincode): the chat keeps its language. */
    static Optional<Lang> of(String text) {
        if (TAMIL.matcher(text).find()) {
            return Optional.of(TA);
        }
        if (DEVANAGARI.matcher(text).find()) {
            return Optional.of(HI);
        }
        if (HINGLISH_WORDS.matcher(text).find()) {
            return Optional.of(HINGLISH);
        }
        return ENGLISH_WORDS.matcher(text).find() ? Optional.of(EN) : Optional.empty();
    }
}
