package com.tripplanner.notification;

/**
 * Cách gom email: {@link #DAILY} = bản tin sáng (đếm ngược + nhắc chốt ngày của MỌI chuyến, 1 email/người/ngày,
 * docs/sdd-pwa-push.md §5.6); {@link #DIGEST} = các sự kiện còn lại, gom theo (người nhận, chuyến).
 */
public enum NotificationChannel {
    DAILY, DIGEST
}
