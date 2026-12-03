package com.tripplanner.notification.daily;

/**
 * Tiêu đề / nội dung push đếm ngược theo mức (docs/sdd-pwa-push.md §3.1). Class thuần, có unit test.
 */
public final class CountdownPushText {

    private CountdownPushText() {
    }

    public record Text(String title, String body, String tab) {
    }

    /**
     * @param firstItem     mục đầu tiên của ngày 1, vd "06:30 Tập trung bến xe"; null nếu chưa có
     * @param dressTheme    dress code ngày 1; null nếu không có
     * @param weatherDay1   vd "☀️ Trời quang · 18–24°C"; null nếu chưa có dự báo
     */
    public static Text of(int daysLeft, String place, String firstItem, String dressTheme, String weatherDay1,
                          CountdownHints.Hint hint) {
        CountdownLevel level = CountdownLevel.of(daysLeft);
        String tab = daysLeft <= 1 ? "itinerary" : hint.tab();
        return switch (level) {
            case TODAY -> new Text("🎒 Hôm nay lên đường · " + place,
                    firstItem != null ? join(firstItem, dressTheme == null ? null : "Dress code " + dressTheme)
                            : join(dressTheme == null ? null : "Dress code " + dressTheme, hint.text()),
                    tab);
            case SOON -> new Text((daysLeft == 1 ? "🌤️ Mai lên đường · " : "🌤️ Còn " + daysLeft + " ngày · ") + place,
                    join(weatherDay1, hint.text()), tab);
            case WEEKS, FAR -> new Text("⏳ Còn " + daysLeft + " ngày · " + place, hint.text(), tab);
        };
    }

    private static String join(String a, String b) {
        if (a == null || a.isBlank()) {
            return b == null ? "" : b;
        }
        return b == null || b.isBlank() ? a : a + " · " + b;
    }
}
