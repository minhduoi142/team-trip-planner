package com.tripplanner.push;

/**
 * Gửi 1 push tới 1 thiết bị (docs/sdd-pwa-push.md §5.2). Tách interface để {@code IntegrationTest} mock, không gọi
 * dịch vụ đẩy thật.
 */
public interface WebPushSender {

    enum Outcome {
        /** 201/202: dịch vụ đẩy đã nhận. */
        DELIVERED,
        /** 404/410: đăng ký không còn (gỡ app, thu hồi quyền) → xoá thiết bị. */
        GONE,
        /** 429/5xx/timeout: thử lại sau. */
        RETRY,
        /** 400/403/413…: lỗi cấu hình hoặc nội dung, không thử lại. */
        REJECTED
    }

    /** {@code retryAfterSeconds} chỉ có khi dịch vụ đẩy trả header Retry-After. */
    record Result(Outcome outcome, int status, Long retryAfterSeconds) {

        public static Result of(Outcome outcome, int status) {
            return new Result(outcome, status, null);
        }
    }

    /**
     * @param payload    JSON chưa mã hoá (sender tự mã hoá RFC 8291 bằng p256dh/auth)
     * @param ttlSeconds dịch vụ đẩy giữ tối đa bao lâu khi máy đang tắt
     * @param urgency    {@code very-low|low|normal|high}
     * @param topic      push mới cùng topic thay push cũ chưa tới máy; null = không dùng
     */
    record Message(String endpoint, String p256dh, String authSecret, byte[] payload, int ttlSeconds, String urgency,
                   String topic) {
    }

    Result send(Message message);
}
