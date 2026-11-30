-- Chat đợt C2 (docs/sdd-trip-chat.md 2.2): ảnh đính kèm (bucket riêng tư) + cache xem trước link.

-- 0..4 ảnh của một tin nhắn, object lưu ở bucket RIÊNG TƯ (chat/{tripId}/{uuid}.{ext})
CREATE TABLE trip_message_images (
    message_id  BIGINT       NOT NULL,
    position    TINYINT      NOT NULL,
    file_key    VARCHAR(200) NOT NULL,
    file_type   VARCHAR(50)  NOT NULL,
    width       INT          NULL,
    height      INT          NULL,
    CONSTRAINT pk_message_images PRIMARY KEY (message_id, position),
    CONSTRAINT uq_message_images_key UNIQUE (file_key),
    CONSTRAINT fk_message_images FOREIGN KEY (message_id) REFERENCES trip_messages (id) ON DELETE CASCADE,
    CONSTRAINT chk_message_image_pos CHECK (position BETWEEN 0 AND 3)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Cache xem trước link dùng chung toàn hệ thống. Khóa = SHA-256 hex của URL đã chuẩn hóa.
CREATE TABLE link_previews (
    url_hash     CHAR(64)      NOT NULL,
    url          VARCHAR(2000) NOT NULL,
    status       VARCHAR(10)   NOT NULL,     -- PENDING | OK | EMPTY | FAILED
    site_name    VARCHAR(100)  NULL,
    title        VARCHAR(300)  NULL,
    description  VARCHAR(500)  NULL,
    image_key    VARCHAR(200)  NULL,         -- thumbnail đã lưu ở bucket CÔNG KHAI: link-thumb/{hash}.{ext}
    image_url    VARCHAR(500)  NULL,         -- thumbnail hiện THẲNG từ nguồn (chỉ YouTube: i.ytimg.com)
    fetched_at   DATETIME(6)   NOT NULL,
    CONSTRAINT pk_link_previews PRIMARY KEY (url_hash),
    CONSTRAINT chk_link_preview_status CHECK (status IN ('PENDING', 'OK', 'EMPTY', 'FAILED')),
    CONSTRAINT chk_link_preview_image CHECK (image_key IS NULL OR image_url IS NULL)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

ALTER TABLE trip_messages
    ADD COLUMN link_url_hash CHAR(64) NULL AFTER body,
    ADD CONSTRAINT fk_messages_link_preview
        FOREIGN KEY (link_url_hash) REFERENCES link_previews (url_hash) ON DELETE SET NULL;
