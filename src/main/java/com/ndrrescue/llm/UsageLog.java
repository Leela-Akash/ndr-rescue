package com.ndrrescue.llm;

/** Where the classifier reports the tokens it used. */
public interface UsageLog {

    void used(String model, int promptTokens, int completionTokens);
}
