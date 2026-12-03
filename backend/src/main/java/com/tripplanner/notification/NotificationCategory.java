package com.tripplanner.notification;

/** Loại thông báo người dùng bật/tắt được (cột *_enabled / push_*_enabled trong user_notification_prefs). */
public enum NotificationCategory {
    COUNTDOWN, MEMBER, EXPENSE,
    /** Nhắc chốt ngày cho chuyến chưa chốt (docs/sdd-pwa-push.md §3.2). */
    PLANNING,
    /** Tin nhắn chat (docs/sdd-pwa-push.md §5.9): chỉ đẩy lên điện thoại, không có email. */
    CHAT
}
