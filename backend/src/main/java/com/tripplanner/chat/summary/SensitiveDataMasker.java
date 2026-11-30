package com.tripplanner.chat.summary;

import java.util.regex.Pattern;

/**
 * Ẩn dữ liệu nhạy cảm trước khi gửi chat cho AI (docs/sdd-chat-summary.md 5.3): email, số điện thoại Việt Nam và dãy
 * từ 9 chữ số liền nhau trở lên (số tài khoản, CCCD, mã đặt chỗ dạng số). Giữ nguyên giá tiền ("1.200.000đ", "500k"),
 * giờ ("22h30") và ngày ("30/11"). Chỉ là một lớp giảm thiểu, không phải bảo đảm.
 */
public final class SensitiveDataMasker {

    static final String HIDDEN_EMAIL = "[email đã ẩn]";
    static final String HIDDEN_NUMBER = "[số đã ẩn]";

    private static final Pattern EMAIL = Pattern.compile("[\\p{L}\\p{N}._%+-]+@[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)+");
    /** 0xxx hoặc +84/84 rồi 8–10 chữ số, cho phép dấu cách / chấm / gạch giữa các chữ số. */
    private static final Pattern PHONE = Pattern.compile("(?<![\\p{N}.,])(?:\\+84|84|0)(?:[ .-]?\\d){8,10}(?![\\p{N}])");
    private static final Pattern LONG_DIGITS = Pattern.compile("(?<!\\p{N})\\d{9,}(?!\\p{N})");

    private SensitiveDataMasker() {
    }

    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = EMAIL.matcher(text).replaceAll(HIDDEN_EMAIL);
        out = PHONE.matcher(out).replaceAll(HIDDEN_NUMBER);
        return LONG_DIGITS.matcher(out).replaceAll(HIDDEN_NUMBER);
    }
}
