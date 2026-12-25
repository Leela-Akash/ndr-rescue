package com.ndrrescue.console;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The recorded events of a shipment in plain words. Each line says only what that event recorded: nothing
 * about retries is claimed unless the write service saw them happen.
 */
final class Timeline {

    /** tone is "good", "bad" or empty. The code stays visible, small, for whoever reads the logs. */
    record Step(String at, String text, String code, String tone) {
    }

    private static final DateTimeFormatter IST = DateTimeFormatter.ofPattern("d MMM, HH:mm:ss", Locale.ENGLISH)
            .withZone(ZoneId.of("Asia/Kolkata"));

    private Timeline() {
    }

    static List<Step> of(List<ConsoleQueries.Event> events) {
        List<Step> steps = new ArrayList<>();
        Set<String> troubled = new HashSet<>(); // writes that had a retry or went unconfirmed
        for (ConsoleQueries.Event event : events) {
            String[] detail = event.detail().split(" ");
            String write = detail[0];
            String tone = "";
            String text = switch (event.type()) {
                case "CONVERSATION_STARTED" -> "Chat started. Failed delivery: " + Labels.reason(event.detail());
                case "WRITE_RETRIED" -> {
                    troubled.add(write);
                    yield "The TMS did not answer properly: retried with the same reference ("
                            + (detail.length > 1 ? detail[1] : "2") + " tries)";
                }
                case "WRITE_VERIFIED" -> {
                    troubled.add(write);
                    yield "No answer from the TMS, so we read the shipment and the change was there. Not sent again";
                }
                case "WRITE_ALREADY_THERE" -> "Already on the shipment, so it was not sent again";
                case "WRITE_SUCCEEDED" -> {
                    tone = "good";
                    yield saved(write) + (troubled.remove(write) ? ", once" : "");
                }
                case "WRITE_UNKNOWN" -> {
                    tone = "bad";
                    troubled.add(write);
                    yield "The TMS has not confirmed the " + noun(write) + ". It will be retried with the same reference";
                }
                case "WRITE_FAILED" -> {
                    tone = "bad";
                    yield "The TMS refused the " + noun(write);
                }
                case "PERSON_ASKED" -> "Customer asked to talk to a person";
                case "RETURN_UNSURE" -> "Return asked for without a clear yes: the parcel is not marked for return";
                case "ADDRESS_NOT_CHANGED" ->
                        "Customer corrected the address: the saved address has not changed yet";
                case "HANDLED" -> "Marked as handled by the ops desk";
                case "WRITE_SUPERSEDED" -> "The " + noun(write)
                        + " was set aside and will not be sent (again): STOP, takeover, return or a newer choice";
                case "REMINDER_SENT" -> "One reminder sent after no reply";
                case "TAKEOVER" -> "The ops desk took over: the agent is paused";
                case "HANDBACK" -> "Handed back to the agent";
                case "SHIPMENT_CLOSED" -> "The parcel is returned or closed: no more changes";
                case "ACTION_NOT_ALLOWED" -> "The brand does not allow this change: left for the team";
                case "MODEL_SKIPPED" -> "Language model not used: " + event.detail();
                case "MODEL_FAILED" -> "The language model did not answer: the rules carried on";
                default -> event.type();
            };
            steps.add(new Step(IST.format(event.at().toInstant()), text, event.type(), tone));
        }
        return steps;
    }

    private static String saved(String write) {
        return switch (write) {
            case "REATTEMPT" -> "New delivery day saved in the TMS";
            case "ADDRESS" -> "New address saved in the TMS";
            case "PAYMENT" -> "Payment link sent by the TMS";
            case "RTO" -> "Return confirmed in the TMS";
            case "OPT_OUT" -> "Opt-out recorded in the TMS";
            default -> write + " saved in the TMS";
        };
    }

    private static String noun(String write) {
        return switch (write) {
            case "REATTEMPT" -> "new delivery day";
            case "ADDRESS" -> "new address";
            case "PAYMENT" -> "switch to online payment";
            case "RTO" -> "return";
            case "OPT_OUT" -> "opt-out";
            default -> write;
        };
    }
}
