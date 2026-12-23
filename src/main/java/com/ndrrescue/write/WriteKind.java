package com.ndrrescue.write;

import com.fasterxml.jackson.databind.JsonNode;

/** The five things we may change in the TMS, and how each one shows that it happened. */
public enum WriteKind {

    REATTEMPT("reattempt"),
    ADDRESS("address"),
    PAYMENT("payment-mode"),
    RTO("rto"),
    OPT_OUT("opt-out");

    private final String path;

    WriteKind(String path) {
        this.path = path;
    }

    String path() {
        return path;
    }

    /**
     * True if the shipment, as the TMS shows it now, is in the state this request asks for.
     * A return keeps the old next_attempt, so the status has to be checked too.
     */
    boolean holds(JsonNode shipment, JsonNode request) {
        return switch (this) {
            case REATTEMPT -> shipment.path("status").asText().equals("REATTEMPT_SCHEDULED")
                    && same(shipment.path("next_attempt"), request, "date", "slot");
            case ADDRESS -> same(shipment.path("address"), request, "line1", "landmark", "pincode");
            case PAYMENT -> shipment.path("payment_mode").asText().startsWith("PREPAID");
            case RTO -> shipment.path("status").asText().startsWith("RTO");
            case OPT_OUT -> shipment.path("opted_out").asBoolean();
        };
    }

    private static boolean same(JsonNode actual, JsonNode wanted, String... fields) {
        for (String field : fields) {
            if (!actual.path(field).asText().equals(wanted.path(field).asText())) {
                return false;
            }
        }
        return true;
    }
}
