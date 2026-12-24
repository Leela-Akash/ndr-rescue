package com.ndrrescue.llm;

import java.util.Optional;

public interface Classifier {

    /** Empty when no model could answer. The text passed in must already be masked. */
    Optional<Label> classify(String maskedText);
}
