package com.ndrrescue.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RescheduleParserTest {

    /** A Thursday. */
    static final LocalDate TODAY = LocalDate.of(2026, 12, 24);

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Please deliver tomorrow evening                                   | 2026-12-25 | evening",
        "I was travelling. Deliver day after tomorrow in the afternoon     | 2026-12-26 | afternoon",
        "Sorry I missed the call. Please come day after tomorrow morning.  | 2026-12-26 | morning",
        "Yes I want it. tomorrow morning works                             | 2026-12-25 | morning",
        "I was not at home, come today evening                             | 2026-12-24 | evening",
        "don't come tomorrow, come on saturday morning                     | 2026-12-26 | morning",
        "Deliver on 26th in the evening                                    | 2026-12-26 | evening",
    })
    void readsDayAndSlot(String text, LocalDate date, String slot) {
        var parsed = RescheduleParser.parse(text, TODAY);

        assertThat(parsed.date()).isEqualTo(date);
        assertThat(parsed.slot()).isEqualTo(slot);
        assertThat(parsed.ambiguous()).isFalse();
    }

    @Test
    void negatedDayIsIgnored() {
        assertThat(RescheduleParser.parse("don't come tomorrow", TODAY).date()).isNull();
    }

    @Test
    void twoDifferentChoicesAreAmbiguous() {
        assertThat(RescheduleParser.parse("tomorrow or saturday", TODAY).ambiguous()).isTrue();
        assertThat(RescheduleParser.parse("tomorrow morning or evening", TODAY).ambiguous()).isTrue();
    }

    @Test
    void sundayAndFarDatesAreReturnedSoTheyCanBeRefused() {
        assertThat(RescheduleParser.parse("sunday", TODAY).date()).isEqualTo(LocalDate.of(2026, 12, 27));
        assertThat(RescheduleParser.parse("on 30th", TODAY).date()).isEqualTo(LocalDate.of(2026, 12, 30));
    }
}
