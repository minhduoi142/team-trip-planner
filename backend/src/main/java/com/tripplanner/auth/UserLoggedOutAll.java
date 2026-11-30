package com.tripplanner.auth;

/** Người dùng vừa bấm "Đăng xuất mọi thiết bị": chat đóng mọi phiên WebSocket của họ (docs/sdd-trip-chat.md 4.1). */
public record UserLoggedOutAll(long userId) {
}
