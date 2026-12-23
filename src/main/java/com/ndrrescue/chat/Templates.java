package com.ndrrescue.chat;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** Every customer-facing sentence. Fixed text, so nothing can ever promise a refund or discount. */
final class Templates {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE d MMM", Locale.ENGLISH);

    static final String ASK_SLOT = "Which time suits you: morning, afternoon or evening?";
    static final String NOT_CONFIRMED = "I have noted your request, but it is not confirmed yet. "
            + "Our team will check it and update you.";
    static final String REJECTED = "I could not book that. Our team will contact you.";
    static final String OPTED_OUT = "You have opted out, so we will not message you again.";

    static final String CANNOT_CHECK = "I cannot check your booking right now. Our team will confirm it.";
    static final String CLARIFY = "Sorry, I did not get that. Tell me a day and morning, afternoon or evening.";

    private Templates() {
    }

    static String opening(String brand, String reasonCode) {
        String problem = switch (reasonCode) {
            case "ADDRESS_ISSUE" -> "we could not find your address";
            case "COD_NOT_READY" -> "the cash was not ready";
            case "CUSTOMER_REFUSED" -> "the parcel was not accepted";
            case "FUTURE_DELIVERY_REQUESTED" -> "you asked us to come later";
            default -> "we could not reach you";
        };
        return "Hi, this is Dellivery about your " + brand + " order: " + problem + ". "
                + "When should we deliver it again? Reply with a day and morning, afternoon or evening.";
    }

    static String askDay(List<LocalDate> openDays) {
        return "Which day should we deliver? We can do " + list(openDays) + ".";
    }

    static String booked(LocalDate date, String slot) {
        return "Done. Your delivery is booked for " + date.format(DAY) + ", " + slot + ". "
                + "Reply with another day or time to change it.";
    }

    static String alreadyBooked(LocalDate date, String slot) {
        return "Your delivery is already booked for " + date.format(DAY) + ", " + slot + ". Thank you.";
    }

    static String changedSince(List<LocalDate> openDays) {
        return "That booking is no longer active. We can deliver on " + list(openDays)
                + ". Reply with a day and time to book again.";
    }

    static String notAvailable(LocalDate date, List<LocalDate> openDays) {
        String why = date.getDayOfWeek() == java.time.DayOfWeek.SUNDAY
                ? "We do not deliver on Sunday."
                : "We cannot deliver on " + date.format(DAY) + ".";
        return why + " We can do " + list(openDays) + ". Which day suits you?";
    }

    static String slotPassed(String slot) {
        return "Today's " + slot + " slot is over. Please choose a later time or another day.";
    }

    private static String list(List<LocalDate> days) {
        return days.stream().map(d -> d.format(DAY)).collect(Collectors.joining(", "));
    }
}
