package com.tripplanner.notification;

/** Đường gửi của 1 dòng outbox (docs/sdd-pwa-push.md Q3). Mỗi dòng gửi và thử lại độc lập. */
public enum NotificationMedium {
    EMAIL, PUSH
}
