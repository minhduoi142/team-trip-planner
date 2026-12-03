package com.tripplanner.notification.daily;

import java.util.List;

/**
 * Gợi ý việc nên làm trong bản tin đếm ngược (docs/sdd-pwa-push.md §3.3): lấy mục đầu tiên còn đúng. Class thuần, có
 * unit test. (Gợi ý "bạn còn nợ nhóm" đã bỏ: tính số dư cần cả bảng chi tiêu, không hợp với job JDBC nhẹ.)
 */
public final class CountdownHints {

    static final int MAX_NAMES = 2;

    private CountdownHints() {
    }

    public enum Kind { CHECKLIST, NO_ITINERARY, PACKING, DEFAULT }

    /** {@code tab}: tab mở khi bấm thông báo. */
    public record Hint(Kind kind, String text, String tab) {
    }

    /**
     * @param myTodos       tên các việc checklist giao cho người nhận mà chưa xong (theo thứ tự)
     * @param hasItinerary  chuyến đã có ít nhất 1 mục lịch trình
     * @param unpacked      số món hành lý cá nhân chưa xếp
     */
    public static Hint pick(int daysLeft, List<String> myTodos, boolean hasItinerary, int unpacked) {
        if (!myTodos.isEmpty()) {
            String names = String.join(", ", myTodos.subList(0, Math.min(MAX_NAMES, myTodos.size())));
            String more = myTodos.size() > MAX_NAMES ? "…" : "";
            return new Hint(Kind.CHECKLIST, "Bạn còn " + myTodos.size() + " việc: " + names + more, "checklist");
        }
        if (!hasItinerary) {
            return new Hint(Kind.NO_ITINERARY, "Nhóm chưa có lịch trình, thêm vài địa điểm nhé", "itinerary");
        }
        if (daysLeft <= CountdownLevel.FORECAST_DAYS && unpacked > 0) {
            return new Hint(Kind.PACKING, unpacked + " món chưa xếp vào vali", "checklist");
        }
        return new Hint(Kind.DEFAULT, daysLeft == 0 ? "Chúc cả nhóm đi vui! 🎉"
                : daysLeft == 1 ? "Mai lên đường rồi!" : "Còn " + daysLeft + " ngày nữa thôi!", "itinerary");
    }
}
