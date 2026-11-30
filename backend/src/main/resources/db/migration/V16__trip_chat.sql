-- Chat nhóm trong chuyến (docs/sdd-trip-chat.md, đợt C1).

-- Tin nhắn. Thứ tự = id (tăng dần), phân trang theo id. sender_id tham chiếu users (không FK tổ hợp tới
-- trip_members) để tin cũ còn lại khi người gửi rời nhóm; "phải là thành viên" kiểm lúc gửi.
CREATE TABLE trip_messages (
    id          BIGINT        NOT NULL AUTO_INCREMENT,
    trip_id     BIGINT        NOT NULL,
    sender_id   BIGINT        NULL,          -- NULL khi tài khoản người gửi bị xóa
    body        VARCHAR(2000) NULL,          -- NULL khi đã xóa mềm (C2: hoặc tin chỉ có ảnh)
    created_at  DATETIME(6)   NOT NULL,
    edited_at   DATETIME(6)   NULL,
    deleted_at  DATETIME(6)   NULL,
    CONSTRAINT pk_trip_messages PRIMARY KEY (id),
    CONSTRAINT fk_messages_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE,
    CONSTRAINT fk_messages_sender FOREIGN KEY (sender_id) REFERENCES users (id) ON DELETE SET NULL,
    INDEX idx_messages_trip (trip_id, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Mốc tin cuối cùng mỗi thành viên đã đọc (đếm chưa đọc). Rời nhóm / xóa chuyến tự xóa theo CASCADE.
-- last_read_id không FK tới trip_messages: chỉ là mốc so sánh, tin đó bị xóa cũng không sao.
CREATE TABLE trip_chat_reads (
    trip_id       BIGINT NOT NULL,
    user_id       BIGINT NOT NULL,
    last_read_id  BIGINT NOT NULL,
    CONSTRAINT pk_chat_reads PRIMARY KEY (trip_id, user_id),
    CONSTRAINT fk_chat_reads_member FOREIGN KEY (trip_id, user_id)
        REFERENCES trip_members (trip_id, user_id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
