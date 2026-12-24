package com.ndrrescue.llm;

import java.util.List;

/** What the model thinks a message means. Only labels come back: it never writes a reply. */
public record Label(List<Intent> intents, String day, String slot, String yesNo) {

    public enum Intent {
        RESCHEDULE, PAY_ONLINE, PAY_QUESTION, RETURN, STOP_MESSAGES, ANGRY, WANTS_MONEY_OFF, OFF_TOPIC
    }
}
