-- PWA + Web Push + bản tin hằng ngày (docs/sdd-pwa-push.md, đợt P2).

-- 1) Đăng ký push: mỗi dòng = 1 trình duyệt trên 1 thiết bị. endpoint dài (FCM ~200, Apple ~300 ký tự) nên UNIQUE
--    trên SHA-256 của nó. Một endpoint chỉ thuộc 1 user: người khác đăng nhập trên cùng máy thì upsert chuyển dòng
--    sang người mới. p256dh/auth là khoá của TRÌNH DUYỆT (dùng để mã hoá gửi tới chính nó), không phải bí mật server.
CREATE TABLE push_subscriptions (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    user_id          BIGINT        NOT NULL,
    endpoint         VARCHAR(1024) NOT NULL,
    endpoint_hash    CHAR(64)      NOT NULL,
    p256dh           VARCHAR(100)  NOT NULL,   -- base64url điểm P-256 không nén (65 byte → 87 ký tự)
    auth_secret      VARCHAR(32)   NOT NULL,   -- base64url 16 byte → 22 ký tự
    device_label     VARCHAR(60)   NOT NULL,   -- "iPhone · Safari", suy ra từ User-Agent lúc đăng ký
    created_at       DATETIME(6)   NOT NULL,
    last_seen_at     DATETIME(6)   NOT NULL,   -- FE gọi lại mỗi lần mở app
    last_success_at  DATETIME(6)   NULL,
    failure_count    TINYINT       NOT NULL DEFAULT 0,   -- số lần liên tiếp bị dịch vụ đẩy từ chối (403…)
    CONSTRAINT pk_push_subscriptions PRIMARY KEY (id),
    CONSTRAINT uq_push_subscriptions_endpoint UNIQUE (endpoint_hash),
    CONSTRAINT fk_push_subscriptions_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    INDEX idx_push_subscriptions_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 2) Outbox: mỗi dòng có đường gửi riêng (EMAIL / PUSH); dòng hằng ngày có hạn dùng (hết ngày thì bỏ).
ALTER TABLE notifications
    ADD COLUMN medium     VARCHAR(8)  NOT NULL DEFAULT 'EMAIL' AFTER type,
    ADD COLUMN expires_at DATETIME(6) NULL AFTER send_after;

ALTER TABLE notifications DROP CHECK chk_notifications_type;
ALTER TABLE notifications
    ADD CONSTRAINT chk_notifications_type CHECK (type IN
        ('COUNTDOWN', 'DATE_REMINDER', 'DATE_REMINDER_FINAL', 'CHAT_MESSAGES',
         'MEMBER_JOINED', 'MEMBER_LEFT', 'MEMBER_REMOVED', 'YOU_WERE_REMOVED',
         'EXPENSE_ADDED', 'EXPENSE_UPDATED', 'EXPENSE_DELETED',
         'SETTLEMENT_PENDING', 'SETTLEMENT_CONFIRMED', 'SETTLEMENT_REJECTED')),
    ADD CONSTRAINT chk_notifications_medium CHECK (medium IN ('EMAIL', 'PUSH'));

-- Dispatcher email và push quét riêng theo medium
ALTER TABLE notifications
    DROP INDEX idx_notifications_due,
    ADD INDEX idx_notifications_due (medium, status, send_after);

-- 3) Tuỳ chọn: loại "nhắc chốt ngày", tần suất email đếm ngược, công tắc cho điện thoại.
--    Không có dòng = mọi thứ bật (như cũ). push_enabled bật sẵn vô hại: chưa đăng ký thiết bị thì không có gì để gửi.
--    push_chat_enabled / push_hide_content dành cho đợt P3 (đẩy tin chat).
ALTER TABLE user_notification_prefs
    ADD COLUMN planning_enabled        BOOLEAN NOT NULL DEFAULT TRUE AFTER expense_enabled,
    ADD COLUMN countdown_email_daily   BOOLEAN NOT NULL DEFAULT TRUE AFTER planning_enabled,
    ADD COLUMN push_enabled            BOOLEAN NOT NULL DEFAULT TRUE AFTER countdown_email_daily,
    ADD COLUMN push_countdown_enabled  BOOLEAN NOT NULL DEFAULT TRUE AFTER push_enabled,
    ADD COLUMN push_planning_enabled   BOOLEAN NOT NULL DEFAULT TRUE AFTER push_countdown_enabled,
    ADD COLUMN push_member_enabled     BOOLEAN NOT NULL DEFAULT TRUE AFTER push_planning_enabled,
    ADD COLUMN push_expense_enabled    BOOLEAN NOT NULL DEFAULT TRUE AFTER push_member_enabled,
    ADD COLUMN push_chat_enabled       BOOLEAN NOT NULL DEFAULT TRUE AFTER push_expense_enabled,
    ADD COLUMN push_hide_content       BOOLEAN NOT NULL DEFAULT FALSE AFTER push_chat_enabled;
