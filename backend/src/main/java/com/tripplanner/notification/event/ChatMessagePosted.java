package com.tripplanner.notification.event;

import java.util.Set;

/**
 * Có tin chat mới (docs/sdd-pwa-push.md §5.9). Phát trong transaction gửi tin.
 *
 * @param preview       nội dung đã gọn khoảng trắng và cắt ngắn; null nếu tin chỉ có ảnh
 * @param activeUserIds người đang mở đúng phòng chat này (đang subscribe WebSocket): khỏi đẩy, họ thấy tin ngay
 */
public record ChatMessagePosted(long tripId, long messageId, long senderId, String preview, int imageCount,
                                Set<Long> activeUserIds) {
}
