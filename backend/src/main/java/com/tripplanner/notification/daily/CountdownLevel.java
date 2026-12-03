package com.tripplanner.notification.daily;

/**
 * Mức nội dung đếm ngược theo số ngày còn lại (docs/sdd-pwa-push.md §3.1). Class thuần.
 * <ul>
 *   <li>{@code TODAY}: n = 0</li>
 *   <li>{@code SOON}: 1–3 (lịch ngày 1, dress code, thời tiết)</li>
 *   <li>{@code WEEKS}: 4–16 (còn trong tầm dự báo thời tiết: việc của bạn, hành lý)</li>
 *   <li>{@code FAR}: &gt; 16 (một dòng + gợi ý)</li>
 * </ul>
 */
public enum CountdownLevel {
    TODAY, SOON, WEEKS, FAR;

    /** Xa hơn mốc này thì không có dự báo thời tiết (Open-Meteo 16 ngày). */
    public static final int FORECAST_DAYS = 16;

    public static CountdownLevel of(int daysLeft) {
        if (daysLeft <= 0) {
            return TODAY;
        }
        if (daysLeft <= 3) {
            return SOON;
        }
        return daysLeft <= FORECAST_DAYS ? WEEKS : FAR;
    }

    /** Email/push có lịch trình + dress code ngày 1. */
    public boolean showsDay1() {
        return this == TODAY || this == SOON;
    }

    /** Có dự báo thời tiết, việc chuẩn bị và hành lý. */
    public boolean showsPreparation() {
        return this != FAR;
    }
}
