package com.tripplanner.chat.summary;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SensitiveDataMaskerTest {

    @ParameterizedTest
    @ValueSource(strings = {"0912345678", "0912 345 678", "0912.345.678", "091-234-5678", "+84 912 345 678",
            "+84912345678", "84912345678", "028 3822 1234"})
    void masksVietnamesePhoneNumbers(String phone) {
        assertThat(SensitiveDataMasker.mask("gọi " + phone + " nhé")).isEqualTo("gọi [số đã ẩn] nhé");
    }

    @Test
    void masksEmailsAndLongDigitRuns() {
        assertThat(SensitiveDataMasker.mask("mail linh.nguyen+trip@gmail.com nha"))
                .isEqualTo("mail [email đã ẩn] nha");
        assertThat(SensitiveDataMasker.mask("STK 1903456789012 Techcombank"))
                .isEqualTo("STK [số đã ẩn] Techcombank");
        assertThat(SensitiveDataMasker.mask("CCCD 079201001234")).isEqualTo("CCCD [số đã ẩn]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.200.000đ", "500k", "22h30", "30/11", "15000000", "12/12/2026", "2 triệu",
            "phòng 0802", "1,5tr"})
    void keepsPricesTimesAndDates(String text) {
        assertThat(SensitiveDataMasker.mask(text)).isEqualTo(text);
    }

    @Test
    void nullAndEmpty() {
        assertThat(SensitiveDataMasker.mask(null)).isNull();
        assertThat(SensitiveDataMasker.mask("")).isEmpty();
    }
}
