package com.ndrrescue.console;

/** Plain words for the codes the screens would otherwise show. An unknown code is shown as it is. */
public final class Labels {

    private Labels() {
    }

    public static String status(String code) {
        return switch (code) {
            case "OPEN" -> "Open";
            case "RESCUED" -> "Rescued";
            case "RETURNING" -> "Returning";
            case "NEEDS_HUMAN" -> "Needs a person";
            case "WITH_PERSON" -> "With a person";
            case "HANDLED" -> "Handled";
            case "OPTED_OUT" -> "Opted out";
            default -> code;
        };
    }

    /** What a confirmed change did, for a chat that later opted out. */
    public static String done(String kind) {
        return switch (kind) {
            case "REATTEMPT" -> "delivery booked";
            case "ADDRESS" -> "address saved";
            case "PAYMENT" -> "payment link sent";
            case "RTO" -> "return requested";
            default -> kind;
        };
    }

    public static String source(String code) {
        return switch (code) {
            case "WEB" -> "Demo chat";
            case "FEED" -> "TMS feed";
            case "EVAL" -> "Test API";
            default -> code;
        };
    }

    public static String reason(String code) {
        return switch (code) {
            case "CUSTOMER_NOT_REACHABLE" -> "Not reachable";
            case "ADDRESS_ISSUE" -> "Address issue";
            case "COD_NOT_READY" -> "Cash not ready";
            case "CUSTOMER_REFUSED" -> "Refused";
            case "FUTURE_DELIVERY_REQUESTED" -> "Asked for later";
            default -> code;
        };
    }

    public static String language(String code) {
        return switch (code) {
            case "EN" -> "English";
            case "HINGLISH" -> "Hinglish";
            case "HI" -> "Hindi";
            case "TA" -> "Tamil";
            default -> code;
        };
    }
}
