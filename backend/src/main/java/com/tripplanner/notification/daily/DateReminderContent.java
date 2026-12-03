package com.tripplanner.notification.daily;

import com.tripplanner.notification.NotificationType;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Nội dung nhắc chốt ngày, riêng từng người (docs/sdd-pwa-push.md §3.2). Dữ liệu chuyến tính 1 lần
 * ({@link TripState}), rồi mỗi người nhận 1 câu phù hợp. Class thuần, có unit test.
 */
public final class DateReminderContent {

    static final int MAX_WAITING_NAMES = 3;
    private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("dd/MM");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd");

    private DateReminderContent() {
    }

    public enum Kind { FINAL, NO_RANGE, READY, NOT_RESPONDED, WAITING, ALL_RESPONDED }

    /** Khung tốt nhất hiện tại: {@code available} người rảnh (AVAILABLE) trên cả khung. */
    public record BestWindow(LocalDate startDate, LocalDate endDate, int available) {
    }

    /**
     * @param memberIds thứ tự hiển thị (vào nhóm sớm trước)
     * @param responded người đã điền ít nhất 1 ngày trong khoảng khảo sát
     * @param best      null nếu chưa ai điền / không có khung nào
     * @param rangeTooShort phần khoảng ngày từ hôm nay ngắn hơn số ngày đi
     */
    public record TripState(long tripId, String title, long ownerId, List<Long> memberIds, Map<Long, String> names,
                            Set<Long> responded, LocalDate plannedStart, LocalDate plannedEnd, boolean rangeTooShort,
                            BestWindow best) {

        public boolean hasRange() {
            return plannedStart != null && plannedEnd != null;
        }
    }

    /** {@code payload} đã gồm {@code pushTitle/pushBody/pushTab} cho PushPayloadBuilder. */
    public record Reminder(NotificationType type, Kind kind, String title, String body, Map<String, Object> payload) {
    }

    /** Dòng FINAL: chỉ Trưởng nhóm. */
    public static Optional<Reminder> finalFor(TripState s, long userId) {
        if (userId != s.ownerId()) {
            return Optional.empty();
        }
        String title = "📅 " + s.title() + ": " + (s.plannedEnd() != null && !s.rangeTooShort()
                ? "khoảng ngày dự kiến đã qua" : "khoảng ngày còn lại quá ngắn");
        return Optional.of(reminder(NotificationType.DATE_REMINDER_FINAL, Kind.FINAL, s, userId, title,
                "Cập nhật lại khoảng ngày dự kiến hoặc chốt ngày đi nhé", "Cập nhật khoảng ngày"));
    }

    /** Dòng nhắc thường; rỗng nếu người này không cần nhận (vd chưa có khoảng ngày mà không phải Trưởng nhóm). */
    public static Optional<Reminder> forRecipient(TripState s, long userId, double readyRatio) {
        boolean owner = userId == s.ownerId();
        String pending = "📅 " + s.title() + " chưa chốt ngày";
        if (!s.hasRange()) {
            return owner ? Optional.of(reminder(NotificationType.DATE_REMINDER, Kind.NO_RANGE, s, userId,
                    "📅 " + s.title() + " chưa có khoảng ngày dự kiến",
                    "Đặt khoảng ngày để mọi người điền lịch rảnh", "Đặt khoảng ngày")) : Optional.empty();
        }
        int total = s.memberIds().size();
        if (owner && isReady(s.best(), total, readyRatio)) {
            return Optional.of(reminder(NotificationType.DATE_REMINDER, Kind.READY, s, userId,
                    "✅ " + s.title() + " đủ người để chốt",
                    range(s.best().startDate(), s.best().endDate()) + ": " + s.best().available() + "/" + total
                            + " người rảnh · Chốt ngay", "Chốt ngày"));
        }
        if (!s.responded().contains(userId)) {
            return Optional.of(reminder(NotificationType.DATE_REMINDER, Kind.NOT_RESPONDED, s, userId, pending,
                    "Bạn chưa điền lịch rảnh – mất 1 phút thôi", "Điền lịch rảnh"));
        }
        List<String> waiting = waitingNames(s);
        if (!waiting.isEmpty()) {
            return Optional.of(reminder(NotificationType.DATE_REMINDER, Kind.WAITING, s, userId, pending,
                    s.responded().size() + "/" + total + " người đã điền · đang chờ " + joinNames(waiting),
                    "Xem lịch rảnh"));
        }
        String body = owner ? "Mọi người đã điền lịch rảnh · chọn khung và chốt ngày thôi"
                : "Mọi người đã điền lịch rảnh · chờ Trưởng nhóm chốt ngày";
        return Optional.of(reminder(NotificationType.DATE_REMINDER, Kind.ALL_RESPONDED, s, userId, pending, body,
                owner ? "Chốt ngày" : "Xem lịch rảnh"));
    }

    static boolean isReady(BestWindow best, int total, double readyRatio) {
        return best != null && total > 0 && best.available() >= Math.max(2, Math.ceil(readyRatio * total));
    }

    /** Tên người chưa điền theo thứ tự thành viên. */
    static List<String> waitingNames(TripState s) {
        List<String> names = new ArrayList<>();
        for (Long id : s.memberIds()) {
            if (!s.responded().contains(id)) {
                names.add(s.names().getOrDefault(id, "Thành viên"));
            }
        }
        return names;
    }

    /** "Mai, Lan, Vy và 2 người khác". */
    static String joinNames(List<String> names) {
        if (names.size() <= MAX_WAITING_NAMES) {
            return String.join(", ", names);
        }
        return String.join(", ", names.subList(0, MAX_WAITING_NAMES)) + " và " + (names.size() - MAX_WAITING_NAMES)
                + " người khác";
    }

    /** "13–15/12" hoặc "30/12–02/01". */
    static String range(LocalDate start, LocalDate end) {
        if (start.equals(end)) {
            return DAY_MONTH.format(start);
        }
        if (start.getYear() == end.getYear() && start.getMonth() == end.getMonth()) {
            return DAY.format(start) + "–" + DAY_MONTH.format(end);
        }
        return DAY_MONTH.format(start) + "–" + DAY_MONTH.format(end);
    }

    private static Reminder reminder(NotificationType type, Kind kind, TripState s, long userId, String title,
                                     String body, String buttonLabel) {
        int total = s.memberIds().size();
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("tripTitle", s.title());
        p.put("kind", kind.name());
        p.put("owner", userId == s.ownerId());
        p.put("total", total);
        p.put("responded", s.responded().size());
        p.put("plannedStart", s.plannedStart() == null ? null : s.plannedStart().toString());
        p.put("plannedEnd", s.plannedEnd() == null ? null : s.plannedEnd().toString());
        if (s.best() != null && kind != Kind.FINAL && kind != Kind.NO_RANGE) {
            p.put("bestText", "Khung tốt nhất hiện tại: " + range(s.best().startDate(), s.best().endDate()) + " · "
                    + s.best().available() + "/" + total + " người rảnh");
        }
        p.put("buttonLabel", buttonLabel);
        p.put("pushTitle", title);
        p.put("pushBody", body);
        p.put("pushTab", "availability");
        return new Reminder(type, kind, title, body, p);
    }
}
