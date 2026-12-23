package com.ndrrescue.tms;

/** A failed TMS call. Status 0 means no answer arrived, so a write may or may not have happened. */
public class TmsException extends RuntimeException {

    private final int status;
    private final String code;
    private final long retryAfterSeconds;

    TmsException(int status, String code, long retryAfterSeconds) {
        super("TMS " + status + " " + code);
        this.status = status;
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    long retryAfterSeconds() {
        return retryAfterSeconds;
    }

    /** True when trying the same request again can help. Other 4xx answers never change. */
    public boolean retryable() {
        return status == 0 || status == 429 || status >= 500;
    }
}
