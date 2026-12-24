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

    static final String NO_PROMISE = "I cannot offer discounts, refunds or free delivery. "
            + "I can set a delivery day: tell me a day and morning, afternoon or evening.";
    static final String CLOSE = "Sorry for the trouble. I will leave it here. Reply any time with a day if you want the parcel.";
    static final String REDIRECT = "I can only help with this delivery. Tell me a day and morning, afternoon or evening.";
    static final String ASK_PAY = "Yes, you can pay online. Shall I send you the payment link? Reply yes or no.";
    static final String PAY_DONE = "Done. A payment link has been sent to you. Please do not pay cash at the door once you have paid online.";
    static final String ASK_RETURN = "Do you want us to return this parcel to the seller? "
            + "Reply yes to confirm, or tell me a day to deliver it.";
    static final String RETURN_DONE = "Done. The parcel will be returned to the seller.";
    static final String KEPT = "Okay, nothing has changed. Which day should we deliver? Morning, afternoon or evening?";
    static final String BAD_PINCODE = "A pincode has 6 digits. Please send the correct pincode.";
    static final String ADDRESS_ALREADY = "Your new address is already saved. Thank you.";
    static final String PAY_ALREADY = "The payment link has already been sent to you.";
    static final String RETURN_ALREADY = "Your parcel is already marked for return.";
    static final String CHANGED = "That has changed since, so please tell me again what you need.";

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

    static String askAddress(List<String> missing) {
        return "Please send your " + String.join(", ", missing) + ".";
    }

    static String notServiceable(String pincode) {
        return "Sorry, we do not deliver to pincode " + pincode + ". Please send another pincode.";
    }

    static String addressSaved(String line1, String landmark, String pincode) {
        return "Done. Address saved: " + line1 + ", near " + landmark + ", " + pincode + ".";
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
