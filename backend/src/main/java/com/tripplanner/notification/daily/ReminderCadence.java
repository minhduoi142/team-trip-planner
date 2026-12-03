package com.tripplanner.notification.daily;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * Tần suất nhắc chốt ngày cho chuyến chưa chốt (docs/sdd-pwa-push.md §3.2). Class thuần, có unit test.
 * <ul>
 *   <li>{@code FINAL}: khoảng ngày dự kiến đã qua, hoặc phần còn lại ngắn hơn số ngày đi → nhắc Trưởng nhóm 1 lần.</li>
 *   <li>{@code STOP}: nhóm im lặng quá {@code stopAfterIdleDays}.</li>
 *   <li>{@code WEEKLY}: im lặng quá {@code weeklyAfterIdleDays} → chỉ gửi vào {@code weeklyDay}.</li>
 *   <li>{@code DAILY}: còn lại.</li>
 * </ul>
 */
public final class ReminderCadence {

    private ReminderCadence() {
    }

    public enum Cadence { DAILY, WEEKLY, FINAL, STOP }

    /**
     * @param lastActivity ngày có hoạt động gần nhất (giờ VN)
     * @param plannedEnd   cuối khoảng ngày dự kiến; null nếu chưa có khoảng
     * @param rangeTooShort phần khoảng ngày từ hôm nay ngắn hơn số ngày đi
     */
    public static Cadence decide(LocalDate today, LocalDate lastActivity, LocalDate plannedEnd, boolean rangeTooShort,
                                 int weeklyAfterIdleDays, int stopAfterIdleDays) {
        if (plannedEnd != null && (plannedEnd.isBefore(today) || rangeTooShort)) {
            return Cadence.FINAL;
        }
        long idle = lastActivity == null ? Long.MAX_VALUE : ChronoUnit.DAYS.between(lastActivity, today);
        if (idle > stopAfterIdleDays) {
            return Cadence.STOP;
        }
        if (idle > weeklyAfterIdleDays) {
            return Cadence.WEEKLY;
        }
        return Cadence.DAILY;
    }

    /** Hôm nay có tạo nhắc thường (DATE_REMINDER) không. FINAL do job xử lý riêng (chống trùng theo khoảng ngày). */
    public static boolean sendsToday(Cadence cadence, LocalDate today, DayOfWeek weeklyDay) {
        return switch (cadence) {
            case DAILY -> true;
            case WEEKLY -> today.getDayOfWeek() == weeklyDay;
            case FINAL, STOP -> false;
        };
    }
}
