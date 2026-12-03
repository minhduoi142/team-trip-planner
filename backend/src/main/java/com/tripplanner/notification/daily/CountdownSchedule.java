package com.tripplanner.notification.daily;

import java.util.List;

/**
 * Hôm nay có gửi EMAIL đếm ngược không (docs/sdd-pwa-push.md §3.1, quyết định O1). Push thì ngày nào cũng gửi.
 * <ul>
 *   <li>Ngày mốc ({@code countdown-days}, mặc định 7/3/1/0): luôn gửi.</li>
 *   <li>Người chọn "Chỉ các mốc": chỉ ngày mốc.</li>
 *   <li>Người chọn "Hằng ngày": mỗi ngày trong {@code dailyDays} ngày cuối (0 = luôn hằng ngày), trước đó mỗi tuần
 *       1 lần (n chia hết cho 7).</li>
 * </ul>
 * Class thuần, có unit test.
 */
public final class CountdownSchedule {

    private CountdownSchedule() {
    }

    public static boolean isMilestone(int daysLeft, List<Integer> milestones) {
        return milestones.contains(daysLeft);
    }

    public static boolean emailToday(int daysLeft, List<Integer> milestones, boolean dailyEmail, int dailyDays) {
        if (daysLeft < 0) {
            return false;
        }
        if (isMilestone(daysLeft, milestones)) {
            return true;
        }
        if (!dailyEmail) {
            return false;
        }
        if (dailyDays <= 0 || daysLeft <= dailyDays) {
            return true;
        }
        return daysLeft % 7 == 0;
    }
}
