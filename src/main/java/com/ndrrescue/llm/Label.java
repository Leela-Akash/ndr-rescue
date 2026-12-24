package com.ndrrescue.llm;

/** What the model thinks a message means. Only labels come back: it never writes a reply. */
public record Label(Intent intent, String day, String slot) {

    public enum Intent {
        RESCHEDULE, PAY_ONLINE, PAY_QUESTION, RETURN, STOP_MESSAGES, YES, NO, ANGRY, WANTS_MONEY_OFF, OFF_TOPIC,
        UNCLEAR
    }
}
