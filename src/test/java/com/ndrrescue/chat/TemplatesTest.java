package com.ndrrescue.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class TemplatesTest {

    /** Saying that someone will do something later is a promise the agent cannot keep by itself. */
    private static final Pattern PROMISES = Pattern.compile(
            "(?i)\\b(will|shall) (contact|update|check|confirm|get back|call|talk)\\b|team will|we will deliver"
                    + "|\\b(karegi|karega|batayegi|batayega)\\b|करेगी|करेगा|बताएगी|बताएगा"
                    + "|தொடர்பு கொள்ளும்|சொல்லும்|உறுதி செய்யும்"
                    + "|i will book|book kar doon|बुक कर दूँ|பதிவு செய்கிறேன்");

    private static final LocalDate DAY = LocalDate.of(2026, 12, 26);
    /** Longer than this is a wall of text on a phone. The opening has to say who we are and why. */
    private static final int LONGEST = 160;
    private static final int LONGEST_OPENING = 210;

    @ParameterizedTest
    @EnumSource(Lang.class)
    void repliesAreShortAndPromiseNothing(Lang lang) {
        Templates say = new Templates(lang);
        List<LocalDate> days = List.of(DAY.minusDays(1), DAY);

        for (String reason : List.of("ADDRESS_ISSUE", "COD_NOT_READY", "CUSTOMER_REFUSED",
                "FUTURE_DELIVERY_REQUESTED", "CUSTOMER_NOT_REACHABLE")) {
            for (boolean formal : new boolean[] {false, true}) {
                assertThat(say.opening("Plum", reason, formal)).hasSizeLessThanOrEqualTo(LONGEST_OPENING)
                        .doesNotContainPattern(PROMISES);
            }
        }
        List<String> replies = List.of(say.askSlot(), say.askDay(days), say.booked(DAY, "afternoon"),
                say.confirmGuess(DAY, "afternoon"), say.askSlotFor(DAY), say.teamWill("Plum"), say.reminder(),
                say.missedPart(), say.askedPerson(true), say.askedPerson(false), say.alreadyBooked(DAY, "afternoon"), say.changedSince(days),
                say.notAvailable(DAY, days), say.slotPassed("morning"), say.notConfirmed(), say.rejected(),
                say.optedOut(), say.parcelClosed(), say.cannotCheck(), say.clarify(), say.noPromise(), say.close(),
                say.redirect(), say.askPay(), say.payDone(), say.askReturn(), say.returnDone(), say.kept(),
                say.badPincode(), say.notServiceable("999999"), say.askAddress(List.of(Templates.Part.values())),
                say.addressAlready(), say.payAlready(), say.returnAlready(), say.changed(),
                say.bookedLast(DAY, "afternoon"), say.returnNotDone());

        assertThat(replies).allSatisfy(reply -> assertThat(reply).hasSizeLessThanOrEqualTo(LONGEST)
                .doesNotContainPattern(PROMISES));
        assertThat(say.askAddress(List.of(Templates.Part.LANDMARK))).doesNotContain(" a nearby");
    }
}
