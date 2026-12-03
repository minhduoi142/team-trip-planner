package com.tripplanner.notification;

/**
 * Loại sự kiện. {@link #category()} và {@link #channel()} suy ra từ type nên không lưu ở DB (BCNF).
 * Thời gian chờ trước khi gửi là cấu hình chung {@code app.notifications.delay-minutes} (mặc định 0 = gửi ngay).
 */
public enum NotificationType {
    COUNTDOWN(NotificationCategory.COUNTDOWN),
    /** Nhắc nhóm chưa chốt ngày (docs/sdd-pwa-push.md §3.2). */
    DATE_REMINDER(NotificationCategory.PLANNING),
    /** Khoảng ngày dự kiến đã qua / không còn đủ ngày: chỉ Trưởng nhóm, 1 lần. */
    DATE_REMINDER_FINAL(NotificationCategory.PLANNING),

    MEMBER_JOINED(NotificationCategory.MEMBER),
    MEMBER_LEFT(NotificationCategory.MEMBER),
    MEMBER_REMOVED(NotificationCategory.MEMBER),
    /** Gửi cho chính người bị mời ra: bỏ qua việc tắt thông báo theo chuyến. */
    YOU_WERE_REMOVED(NotificationCategory.MEMBER),

    EXPENSE_ADDED(NotificationCategory.EXPENSE),
    EXPENSE_UPDATED(NotificationCategory.EXPENSE),
    EXPENSE_DELETED(NotificationCategory.EXPENSE),
    SETTLEMENT_PENDING(NotificationCategory.EXPENSE),
    SETTLEMENT_CONFIRMED(NotificationCategory.EXPENSE),
    SETTLEMENT_REJECTED(NotificationCategory.EXPENSE),
    /** Tin chat mới, gộp theo chuyến (chỉ PUSH). */
    CHAT_MESSAGES(NotificationCategory.CHAT);

    private final NotificationCategory category;

    NotificationType(NotificationCategory category) {
        this.category = category;
    }

    public NotificationCategory category() {
        return category;
    }

    public NotificationChannel channel() {
        return isDaily() ? NotificationChannel.DAILY : NotificationChannel.DIGEST;
    }

    /** Thuộc bản tin sáng: email gom theo người nhận (mọi chuyến), dòng hết hạn cuối ngày. */
    public boolean isDaily() {
        return this == COUNTDOWN || this == DATE_REMINDER || this == DATE_REMINDER_FINAL;
    }

    /** Tắt thông báo theo chuyến có áp dụng không (người đã bị mời ra không còn quyền tắt/bật). */
    public boolean respectsTripMute() {
        return this != YOU_WERE_REMOVED;
    }
}
