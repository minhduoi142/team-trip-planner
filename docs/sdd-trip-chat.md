# SDD – Chat nhóm trong chuyến đi

**Dự án:** Team Trip Planner  
**Phụ thuộc:** Phase 1 (thành viên, `TripAccessService`, JWT 15 phút + refresh token), bucket MinIO riêng tư (`docs/sdd-trip-documents.md`), sự kiện `MemberLeft` (`docs/sdd-email-notifications.md`)  
**Trạng thái:** Đã duyệt. **C1 (chat chữ) và C2 (ảnh + link preview) đã xong** (xem mục 9, 10)

Triển khai theo 2 đợt độc lập, mỗi đợt chạy & kiểm thử được ngay:
- **C1 – Chat chữ:** WebSocket STOMP (in-memory simple broker), lưu MySQL, đếm chưa đọc, sửa/xóa tin, chỉ báo "đang gõ".
- **C2 – Ảnh & Link preview:** upload tối đa 4 ảnh vào bucket riêng tư, tách URL và tải thẻ xem trước (chống SSRF) + lưu thumbnail vào bucket công khai.

---

## 1. Mục tiêu & Phạm vi

### 1.1 Mục tiêu
Mỗi chuyến đi có **một phòng chat chung** cho toàn bộ thành viên trong chuyến, giúp trao đổi lịch trình/chi phí ngay trong app mà không cần lập nhóm chat ngoài.

### 1.2 Quyết định kiến trúc đã chốt
| # | Quyết định | Lý do phù hợp VPS ~1 GB RAM |
|---|---|---|
| 1 | Dùng **WebSocket (STOMP + simple in-memory broker)** để đẩy sự kiện tức thời, có kiểm tra bảo mật ở từng bước (mục 4) | Không phải cài thêm Redis/RabbitMQ (~20–30 MB RAM tăng thêm, không thêm container) |
| 2 | Tin nhắn **lưu thẳng vào MySQL**, phân trang cursor theo `id`; **không giữ lịch sử chat trong RAM** | Tránh OOM trên container backend `-Xmx384m` và không mất dữ liệu khi restart |
| 3 | **Không cho tải file video lên.** Video chia sẻ qua link (YouTube, Drive, TikTok…), hiện thẻ xem trước | Tránh tốn băng thông và dung lượng MinIO |
| 4 | Link trong tin nhắn tự động hiển thị **thẻ xem trước** (ảnh thumbnail, tên trang, tiêu đề, mô tả) | Đạt trải nghiệm giống app chat mà vẫn an toàn (chống SSRF) |

### 1.3 Mặc định đề xuất (sửa được trước khi duyệt)
| # | Mặc định |
|---|---|
| 5 | **Gửi tin qua REST, nhận sự kiện qua WebSocket.** Client không gửi tin nhắn văn bản qua socket để mọi bước auth, validate, transaction và rate-limit đi qua một luồng thống nhất |
| 6 | Mọi thành viên trong chuyến (kể cả `VIEWER`) đều xem và nhắn tin được |
| 7 | **Sửa** tin của chính mình trong **15 phút** kể từ `created_at` (hiển thị nhãn "đã sửa"). **Xóa** tin của mình bất cứ lúc nào; `OWNER` xóa được tin của người khác. Tin đã xóa mềm hiển thị "Tin nhắn đã bị xóa" (`body = NULL`, xóa sạch ảnh đính kèm) |
| 8 | Thành viên rời nhóm / bị xóa: tin nhắn cũ **giữ lại**, hiển thị tên kèm nhãn `(đã rời nhóm)` |
| 9 | Đặt tại tab mới **"Chat"** (`?tab=chat`) trong `TripDetailPage`, có chấm số tin chưa đọc |
| 10 | Ảnh gửi trong chat lưu tại **bucket MinIO riêng tư** (`MINIO_PRIVATE_BUCKET`), chỉ thành viên chuyến xem được qua backend stream (giống ví giấy tờ) |
| 11 | **Không** mã hóa đầu cuối (E2EE). Bảo mật dựa trên: kiểm tra thành viên ở cả REST & WS, `wss://` trên đường truyền, MySQL không mở port ra ngoài |

### 1.4 Ngoài phạm vi
- Tải lên file video, tài liệu bất kỳ, tin nhắn thoại.
- Nhắn riêng 1–1, nhiều phòng chat trong một chuyến, reply theo luồng (thread), reaction, `@mention`.
- Web Push notification trên điện thoại hoặc gửi email cho từng tin nhắn.
- Tìm kiếm toàn văn (full-text search) trong lịch sử chat.
- Chạy đa instance backend song song (in-memory simple broker chỉ đúng cho **1 instance** như cấu hình `docker-compose.prod.yml` hiện tại; mở rộng ngang sau này mới cần STOMP broker relay ngoài).

---

## 2. Cơ sở dữ liệu & Ràng buộc toàn vẹn

### 2.1 Đợt C1 – `V16__trip_chat.sql`
```sql
CREATE TABLE trip_messages (
    id          BIGINT        NOT NULL AUTO_INCREMENT,
    trip_id     BIGINT        NOT NULL,
    sender_id   BIGINT        NULL,          -- NULL khi tài khoản người gửi bị xóa
    body        VARCHAR(2000) NULL,          -- NULL khi đã xóa mềm, hoặc tin chỉ gồm ảnh (C2)
    created_at  DATETIME(6)   NOT NULL,
    edited_at   DATETIME(6)   NULL,
    deleted_at  DATETIME(6)   NULL,
    CONSTRAINT pk_trip_messages PRIMARY KEY (id),
    CONSTRAINT fk_messages_trip FOREIGN KEY (trip_id) REFERENCES trips (id) ON DELETE CASCADE,
    CONSTRAINT fk_messages_sender FOREIGN KEY (sender_id) REFERENCES users (id) ON DELETE SET NULL,
    INDEX idx_messages_trip (trip_id, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Mốc tin cuối cùng mỗi thành viên đã đọc (dùng để đếm số chưa đọc). Rời nhóm tự xóa theo CASCADE.
CREATE TABLE trip_chat_reads (
    trip_id       BIGINT NOT NULL,
    user_id       BIGINT NOT NULL,
    last_read_id  BIGINT NOT NULL,
    CONSTRAINT pk_chat_reads PRIMARY KEY (trip_id, user_id),
    CONSTRAINT fk_chat_reads_member FOREIGN KEY (trip_id, user_id)
        REFERENCES trip_members (trip_id, user_id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
```

**Ghi chú thiết kế & BCNF (C1):**
- **Phân trang theo `id` (cursor pagination):** `id` tăng đơn điệu nên không lệch thứ tự khi hai tin nhắn cùng timestamp và tận dụng trực tiếp index `(trip_id, id)`.
- `sender_id` tham chiếu `users(id)` (`ON DELETE SET NULL`), **không** dùng FK tổ hợp tới `trip_members`, để tin cũ vẫn còn khi người gửi rời nhóm. Quyền thành viên được kiểm tra lúc gửi tin.
- `last_read_id` không đặt FK tới `trip_messages` để tránh lỗi/khóa khi tin mốc đó bị xóa.
- Số tin chưa đọc **không lưu DB**, tính động bằng `COUNT(*)` với điều kiện `trip_id = :tripId AND id > COALESCE(last_read_id, 0) AND (sender_id IS NULL OR sender_id <> :userId) AND deleted_at IS NULL`.
- `TripService.delete`: `trip_chat_reads` có `ON DELETE CASCADE` từ `trip_members` và `trip_messages` có `ON DELETE CASCADE` từ `trips` nên DB tự dọn theo đúng thứ tự hiện tại (`memberRepository.deleteAllByTripId` → `tripRepository.deleteById`).
- `IntegrationTest.cleanDatabase`: bổ sung `DELETE FROM trip_messages` (trước `trips`/`users`; `trip_chat_reads` cascade theo `trip_members`).

### 2.2 Đợt C2 – `V17__chat_attachments.sql`
```sql
-- 0..4 ảnh của một tin nhắn, object lưu ở bucket RIÊNG TƯ
CREATE TABLE trip_message_images (
    message_id  BIGINT       NOT NULL,
    position    TINYINT      NOT NULL,
    file_key    VARCHAR(200) NOT NULL,
    file_type   VARCHAR(50)  NOT NULL,
    width       INT          NULL,
    height      INT          NULL,
    CONSTRAINT pk_message_images PRIMARY KEY (message_id, position),
    CONSTRAINT fk_message_images FOREIGN KEY (message_id) REFERENCES trip_messages (id) ON DELETE CASCADE,
    CONSTRAINT chk_message_image_pos CHECK (position BETWEEN 0 AND 3)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Cache xem trước link dùng chung toàn hệ thống. Khóa = SHA-256 hex (64 ký tự) của URL chuẩn hóa.
CREATE TABLE link_previews (
    url_hash     CHAR(64)      NOT NULL,
    url          VARCHAR(2000) NOT NULL,
    status       VARCHAR(10)   NOT NULL,     -- PENDING | OK | EMPTY | FAILED
    site_name    VARCHAR(100)  NULL,
    title        VARCHAR(300)  NULL,
    description  VARCHAR(500)  NULL,
    image_key    VARCHAR(200)  NULL,         -- thumbnail đã lưu ở bucket CÔNG KHAI: link-thumb/{hash}.{ext}
    image_url    VARCHAR(500)  NULL,         -- thumbnail hiện THẲNG từ nguồn (chỉ YouTube: i.ytimg.com), không lưu MinIO
    fetched_at   DATETIME(6)   NOT NULL,
    CONSTRAINT pk_link_previews PRIMARY KEY (url_hash),
    CONSTRAINT chk_link_preview_status CHECK (status IN ('PENDING', 'OK', 'EMPTY', 'FAILED')),
    CONSTRAINT chk_link_preview_image CHECK (image_key IS NULL OR image_url IS NULL)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

ALTER TABLE trip_messages
    ADD COLUMN link_url_hash CHAR(64) NULL AFTER body,
    ADD CONSTRAINT fk_messages_link_preview
        FOREIGN KEY (link_url_hash) REFERENCES link_previews (url_hash) ON DELETE SET NULL;
```

**Ghi chú thiết kế & BCNF (C2):**
- **BCNF cho link preview:** `trip_messages` chỉ lưu khóa ngoại `link_url_hash` trỏ sang `link_previews(url_hash)`, **không** lưu trùng cột `link_url` ở hai bảng. Khi gửi/sửa tin có URL hợp lệ, service chuẩn hóa URL → tính `url_hash = SHA-256(url)` → `INSERT IGNORE` bản ghi `PENDING` vào `link_previews` (nếu chưa có) rồi gán `link_url_hash` cho tin nhắn.
- `position` (`TINYINT`) ánh xạ sang `Integer` với `columnDefinition = "TINYINT"` theo chuẩn Hibernate `ddl-auto=validate`.
- `CHECK` logic: tin nhắn chưa xóa (`deleted_at IS NULL`) phải có `body` không rỗng **hoặc** có ít nhất 1 ảnh (kiểm tra tại tầng service).
- `IntegrationTest.cleanDatabase`: bổ sung `DELETE FROM link_previews` sau `DELETE FROM trip_messages`.

### 2.3 Chỗ phải cập nhật ở module khác
- **`SecurityConfig`:** mở `permitAll()` cho `/ws/**` (chỉ bước HTTP upgrade; xác thực JWT thật sự thực hiện ở STOMP `CONNECT` và `Origin` check ở `HandshakeInterceptor`).
- **`AuthService.logoutAll(userId)`:** bổ sung `ApplicationEventPublisher` phát sự kiện `UserLoggedOutAll(userId)` (sau `revokeAll`) để đóng mọi phiên WebSocket đang mở của user đó.
- **`TripMemberService.removeMember`:** đã sẵn có `events.publishEvent(new MemberLeft(tripId, userId, actorId))` — chat module chỉ cần lắng nghe `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` để đóng phiên WebSocket đang subscribe chuyến đó của user rời nhóm.
- **`TripService.delete` (đợt C2):** trước khi xóa `trip`, lấy toàn bộ `file_key` từ `trip_message_images` thuộc `tripId` và xóa khỏi bucket riêng tư qua `StorageService.deletePrivate` sau commit (`TransactionSynchronization.afterCommit`), lỗi chỉ ghi log (tương tự `documentService.deleteFilesOfTripAfterCommit(tripId)`).
- **`AppProperties` & `application.yml`:** thêm record `Chat(...)` vào `AppProperties` và khối `app.chat.*`.

---

## 3. Backend – package `com.tripplanner.chat`

### 3.1 Hạ tầng WebSocket & Giới hạn tài nguyên
- Dependency mới (C1): `spring-boot-starter-websocket`.
- Endpoint: `/ws/chat` (WebSocket thuần, **không** bật SockJS).
- STOMP Broker (`WebSocketMessageBrokerConfigurer`):
  - Simple in-memory broker với prefix `/topic`; application destination prefix `/app`.
  - Kênh được phép `SUBSCRIBE`: `/topic/trips/{tripId}/chat`.
  - Kênh được phép `SEND`: `/app/trips/{tripId}/typing` (chỉ dùng cho chỉ báo đang gõ).
- **Giới hạn RAM & kết nối** (cấu hình qua `app.chat.*`):
  - `maxMessageSize`: 8 KB (`8 * 1024` bytes)
  - `sendBufferSizeLimit`: 512 KB (`512 * 1024` bytes), `sendTimeLimit`: 10.000 ms
  - Heartbeat server ↔ client: `25_000 ms` (dùng `ThreadPoolTaskScheduler` pool size 1–2 thread)
  - Tối đa **5 kết nối / user** và **300 kết nối toàn server**; vượt giới hạn → từ chối kết nối (client tự fallback sang poll REST `?after=`).

### 3.2 REST API (prefix `/api/v1`)
| Method | Endpoint | Quyền | Ghi chú |
|---|---|---|---|
| `GET` | `/trips/{tripId}/messages?before={id}&limit=50` | `VIEWER+` | Lấy tối đa `limit` (1..50, mặc định 50) tin có `id < before`; bỏ `before` = 50 tin mới nhất. Danh sách trả về theo `id` **tăng dần** |
| `GET` | `/trips/{tripId}/messages?after={id}` | `VIEWER+` | Lấy tin có `id > after` (tối đa 200 tin, `id` tăng dần) khi reconnect WS hoặc polling fallback |
| `POST` | `/trips/{tripId}/messages` | `VIEWER+` | `201 Created`; body `SendMessageRequest`; kiểm quyền + validate + rate-limit → lưu DB → `afterCommit` phát sự kiện `NEW` qua WS |
| `PUT` | `/messages/{id}` | Người gửi, trong 15 phút | `EditMessageRequest`; quá 15 phút → `409 MESSAGE_EDIT_EXPIRED`; đã xóa → `404 MESSAGE_NOT_FOUND`; `afterCommit` phát `EDITED` |
| `DELETE` | `/messages/{id}` | Người gửi hoặc `OWNER` | `200 OK` trả `MessageResponse` đã xóa mềm (`body = null`, `deleted = true`, xóa ảnh ở MinIO `afterCommit`) + phát `DELETED` qua WS |
| `PUT` | `/trips/{tripId}/messages/read` | `VIEWER+` | `MarkChatReadRequest(lastReadId)`; chỉ tăng `last_read_id = GREATEST(last_read_id, :lastReadId)` (không cho lùi) |
| `GET` | `/trips/{tripId}/messages/unread` | `VIEWER+` | `UnreadCountResponse(unreadCount)` dùng cho chấm đỏ trên tab khi không mở tab Chat |
| `POST` | `/trips/{tripId}/chat-images` *(C2)* | `VIEWER+` | Multipart `file` (JPG/PNG/WebP, ≤ 10 MB, kiểm magic bytes `ImageType`); lưu bucket riêng tư `chat/{tripId}/{uuid}.{ext}` |
| `GET` | `/messages/{id}/images/{index}` *(C2)* | `VIEWER+` của chuyến | Kiểm quyền thành viên chuyến → stream bytes từ bucket riêng tư với `Cache-Control: private, max-age=3600`, `X-Content-Type-Options: nosniff` |

- `clientId` (UUID ≤ 36 ký tự do client sinh) không lưu DB; được phản hồi lại trong `POST` response và `ChatEvent(NEW)` để FE thay thế bong bóng "đang gửi" thành tin thật mà không bị trùng.
- **Tối ưu query danh sách thành viên:** tải map `memberIds` hiện tại của `tripId` một lần mỗi trang tin để gán `senderLeft = (senderId == null || !currentMemberIds.contains(senderId))`, tránh N+1 query.

### 3.3 DTO chi tiết (`com.tripplanner.chat.dto`, Java `record`)
Để FE copy 1:1 sang `frontend/src/types/chat.ts`:

```java
// C1 Request DTOs
public record SendMessageRequest(
        @Size(max = 2000) String body,       // C1: bắt buộc có chữ sau trim; C2: bắt buộc nếu imageKeys rỗng
        @Size(max = 36) String clientId,
        @Size(max = 4) List<@NotBlank @Size(max = 200) String> imageKeys // C2 (null hoặc rỗng ở C1)
) {}

public record EditMessageRequest(
        @NotBlank @Size(max = 2000) String body
) {}

public record MarkChatReadRequest(
        @NotNull @Positive Long lastReadId
) {}

// Response & Event DTOs
public record ChatImageResponse(
        int index,
        Integer width,
        Integer height
) {}

public record LinkPreviewResponse(
        String url,
        String status,      // "PENDING" | "OK" | "EMPTY" | "FAILED"
        String siteName,
        String title,
        String description,
        String imageUrl     // image_url (YouTube, hiện thẳng) hoặc publicUrl(image_key); null nếu không có
) {}

public record MessageResponse(
        Long id,
        Long senderId,             // null nếu user đã xóa tài khoản
        String senderName,         // "Người dùng đã xóa" nếu senderId == null
        String senderAvatarUrl,
        boolean senderLeft,
        String body,               // null nếu deleted == true hoặc tin chỉ có ảnh
        Instant createdAt,
        Instant editedAt,
        boolean deleted,
        boolean mine,              // false trong ChatEvent WS (FE tự tính từ userId)
        boolean canEdit,           // false trong ChatEvent WS (FE tự tính từ mine + createdAt + window)
        boolean canDelete,         // false trong ChatEvent WS (FE tự tính từ mine || OWNER)
        String clientId,           // chỉ có trong POST response và sự kiện NEW
        List<ChatImageResponse> images,      // [] khi chưa có C2 hoặc không có ảnh
        LinkPreviewResponse link             // null khi không có link hoặc chưa có C2
) {}

public record MessagePageResponse(
        List<MessageResponse> messages,
        boolean hasMore,
        long lastReadId,
        long unreadCount
) {}

public record UnreadCountResponse(long unreadCount) {}

public record ChatImageUploadResponse(
        String imageKey,
        Integer width,
        Integer height
) {}

public record ChatEvent(
        String type,               // "NEW" | "EDITED" | "DELETED" | "PREVIEW" | "TYPING"
        MessageResponse message,   // non-null với NEW/EDITED/DELETED/PREVIEW; null với TYPING
        Long userId,               // non-null với TYPING
        String userName            // non-null với TYPING
) {}
```

- `body` được `trim()` trước khi validate rỗng; tin chỉ gồm khoảng trắng bị từ chối (`400 VALIDATION_ERROR`).

### 3.4 Mã lỗi mới (thêm vào `ErrorCode.java` và `frontend/src/types/api.ts`)
| Code | HTTP | Thông báo (tiếng Việt) |
|---|---|---|
| `MESSAGE_NOT_FOUND` | 404 | Không tìm thấy tin nhắn |
| `MESSAGE_EDIT_EXPIRED` | 409 | Chỉ sửa được tin trong 15 phút sau khi gửi |
| `CHAT_RATE_LIMITED` | 429 | Bạn gửi nhanh quá, chờ vài giây nhé |

*(Các lỗi ảnh không hợp lệ / quá dung lượng dùng lại `UNSUPPORTED_MEDIA_TYPE`, `FILE_TOO_LARGE`, `STORAGE_UNAVAILABLE`, `BAD_REQUEST` đã có.)*

---

## 4. Bảo mật

### 4.1 Kết nối & phân quyền WebSocket
| Bước / Tình huống | Cơ chế kiểm tra |
|---|---|
| HTTP Handshake (`/ws/chat`) | `HandshakeInterceptor` kiểm tra header `Origin` khớp danh sách `app.cors.allowedOrigins` (chống Cross-Site WebSocket Hijacking) |
| `STOMP CONNECT` | `ChannelInterceptor` đọc header `Authorization: Bearer <token>`, xác thực bằng `JwtDecoder` sẵn có; kiểm tra giới hạn kết nối/user & toàn server; lưu `userId` + `expiresAt` vào session attributes + `ChatSessionRegistry` |
| `STOMP SUBSCRIBE` | Chỉ chấp nhận đích khớp `/topic/trips/{tripId}/chat`; gọi `TripAccessService.require(tripId, userId, TripRole.VIEWER)`; ghi nhận subscription `(sessionId -> tripId)` |
| `STOMP SEND` | Chỉ chấp nhận đích `/app/trips/{tripId}/typing`; kiểm tra user thuộc chuyến (từ session subscription / `TripAccessService`) và throttle tối đa 1 lần / 2 giây / user / trip. Mọi `SEND` đích khác đều ném exception từ chối |
| Token hết hạn | Job định kỳ mỗi **30 giây** quét `ChatSessionRegistry`, đóng các session có `expiresAt <= now` với close code chuẩn. FE nhận đóng kết nối → chạy `refreshSession()` → reconnect bằng token mới |
| Rời nhóm / bị kick | Listener `@TransactionalEventListener(AFTER_COMMIT)` nhận `MemberLeft(tripId, userId, ...)` → đóng ngay mọi WS session của `userId` đang subscribe `tripId` |
| Đăng xuất mọi thiết bị | Listener `@TransactionalEventListener(AFTER_COMMIT)` nhận `UserLoggedOutAll(userId)` → đóng toàn bộ WS session của `userId` |

### 4.2 Nội dung, chống XSS & Rate Limiting tiết kiệm RAM
- **Plain text only:** Backend không parse/render HTML trong `body`; FE render chuỗi thuần qua React JSX (không `dangerouslySetInnerHTML`, không markdown). Link hiển thị bằng component tách URL chỉ nhận `http://` và `https://` (`rel="noopener noreferrer" target="_blank"`).
- **Rate limit (in-memory, có dọn rác):** `ChatRateLimiter` giới hạn **10 tin / 10 giây** và **60 tin / 5 phút** theo `userId` (`CHAT_RATE_LIMITED`). Dữ liệu theo dõi lưu tối đa ~1.000 entries gần nhất và dọn tự động entry quá hạn 5 phút để không rò rỉ RAM (heap backend giới hạn 384 MB, `-Xmx384m`).
- **Privacy log:** Không log nội dung `body` của tin nhắn ở mức `INFO`/`WARN`/`ERROR`.

### 4.3 Link preview – Chống SSRF (đợt C2)
Server chỉ tải URL người dùng gửi sau khi đi qua lớp thuần `SafeUrl`:
1. Chỉ cho phép scheme `http` / `https`, port mặc định hoặc `80` / `443`; từ chối URL chứa `user:pass@`.
2. Phân giải DNS (`InetAddress.getAllByName`), **từ chối nếu bất kỳ IP nào trả về** thuộc dải nội bộ/đặc biệt: loopback (`127.0.0.0/8`, `::1`), private (`10/8`, `172.16/12`, `192.168/16`, `fc00::/7`), link-local (`169.254/16`, `fe80::/10`), CGNAT (`100.64/10`), unspecified (`0.0.0.0`, `::`), multicast.
3. Kết nối HTTP trực tiếp tới địa chỉ IP đã xác thực (giữ header `Host` nguyên gốc và SNI phù hợp, tránh DNS rebinding).
4. **Không** bật auto-redirect; tự theo tối đa **3 bước redirect** và gọi `SafeUrl` kiểm lại toàn bộ từng URL đích.
5. Timeout chặt: connect `2s`, read `3s`. Chỉ đọc nếu `Content-Type` bắt đầu bằng `text/html` hoặc `application/xhtml+xml`, đọc tối đa **512 KB**.
6. Tải ảnh thumbnail (`og:image`): áp dụng cùng quy tắc `SafeUrl`, đọc tối đa **1 MB**, kiểm tra magic bytes qua `ImageType` trước khi upload lên MinIO.
7. **Bảo vệ RAM/CPU VPS:** Executor riêng tối đa **2 lượt fetch đồng thời** toàn server (hàng đợi giới hạn, quá tải bỏ qua để không nghẽn); mỗi user tối đa **10 lần kích hoạt fetch link / phút** (vượt ngưỡng thì tin nhắn vẫn gửi bình thường, chỉ bỏ qua bước preview). User-Agent chung `TripPlanner/1.0`, không kèm cookie hay dữ liệu user.

---

## 5. Ảnh đính kèm & Link preview chi tiết (đợt C2)

### 5.1 Ảnh riêng tư trong chat
- FE nén ảnh (tối đa 1920px, WebP/JPEG như `lib/imageCompress.ts`), upload qua `POST /trips/{tripId}/chat-images` → lưu vào bucket riêng tư với key `chat/{tripId}/{uuid}.{ext}` (tận dụng `StorageService.putPrivate`).
- Khi gửi tin, `SendMessageRequest.imageKeys` (0..4 key) phải:
  1. Đúng prefix `chat/{tripId}/` (ngăn lấy key từ chuyến khác).
  2. Chưa gắn với `trip_message_images` nào trước đó.
- Ảnh tải lên nhưng không bấm gửi tin: job dọn dẹp chạy hàng đêm liệt kê/xóa object dưới `chat/` cũ hơn **24 giờ** chưa có trong `trip_message_images` (hoặc lưu danh sách chờ dọn nhẹ trong `StorageService` / `listPrivate`). *(Cụ thể khi triển khai C2: dùng `MinioClient.listObjects` prefix `chat/` trong `MinioStorageService` để lọc object `lastModified < now - 24h` không nằm trong DB.)*
- Khi xóa tin nhắn hoặc xóa chuyến: gọi `StorageService.deletePrivate` sau khi DB commit (`TransactionSynchronization.afterCommit`).

### 5.2 Luồng Link preview
1. `LinkExtractor` (lớp thuần) tách URL `http/https` đầu tiên trong `body` (bỏ dấu câu kết câu như `.`, `,`, `)`, bỏ `#fragment` và tham số tracking `utm_*`, `fbclid`, `gclid`, `si`...).
2. Tính `urlHash = SHA-256(normalizedUrl)`. Tìm trong `link_previews`:
   - Nếu đã có và còn hạn (`OK` < 7 ngày; `EMPTY`/`FAILED` < 1 giờ; `PENDING` < **2 phút**) → gắn ngay vào `MessageResponse`.
   - **`PENDING` quá 2 phút coi như hết hạn** (server khởi động lại giữa lúc đang tải, hoặc hàng đợi bị bỏ qua vì quá tải): lần đọc hoặc gửi tiếp theo sẽ tải lại, nên thẻ xem trước không kẹt mãi ở khung xương. Khi trả về cho FE, `PENDING` đã quá hạn được trả là `FAILED`.
   - Nếu chưa có hoặc đã hết hạn → cập nhật/tạo trạng thái `PENDING` trong `link_previews` (với `fetched_at` hiện tại), trả response `link.status = "PENDING"`, và sau commit đẩy task bất đồng bộ đi fetch.
3. **YouTube URL:** nhận diện domain `youtube.com`/`youtu.be`, tách `videoId` (đúng 11 ký tự `[A-Za-z0-9_-]`), gọi oEmbed chính thức của YouTube (`https://www.youtube.com/oembed?url=...&format=json`) để lấy tiêu đề và tên kênh. Thumbnail **hiện thẳng** từ `https://i.ytimg.com/vi/{videoId}/hqdefault.jpg` (lưu vào `image_url`), **không tải về MinIO**: link ảnh này cố định theo `videoId`, không hết hạn và cho nhúng từ trang khác. Server tự dựng URL từ `videoId` đã kiểm, không dùng URL ảnh do bên ngoài trả về. oEmbed lỗi thì vẫn có ảnh, tiêu đề để trống.
   - **TikTok không làm được như vậy**, vì hai lý do đã kiểm thực tế (29/11/2026): (a) oEmbed của TikTok hiện không trả `thumbnail_url` (chỉ có id video), trang video thì chặn bot; (b) khi có trả, link ảnh là link có chữ ký, **hết hạn sau vài ngày**, hiện thẳng thì ảnh sẽ chết. Vì vậy với TikTok: gọi oEmbed; nếu có `thumbnail_url` (host thuộc CDN của TikTok, kiểm qua `SafeUrl`) thì **tải về MinIO** như các trang thường; nếu không có thì `EMPTY`, FE hiện thẻ gọn "TikTok" kèm đường link.
4. **HTML thường:** dùng **Jsoup** (thư viện mới duy nhất ngoài `spring-boot-starter-websocket`, ~400 KB) parse từ 512 KB HTML đã tải an toàn qua `SafeUrl`, lấy `og:title`, `og:description`, `og:image`, `og:site_name` (dự phòng `<title>` và `<meta name="description">`).
5. **Thumbnail (mọi trang trừ YouTube):** nếu lấy được ảnh hợp lệ (`ImageType`), lưu vào **bucket công khai** qua `StorageService.put("link-thumb/" + hash + "." + ext, ...)` để `<img>` tải thẳng qua URL công khai (`StorageService.publicUrl`).
6. Lưu kết quả vào `link_previews` (`OK`, `EMPTY` hoặc `FAILED`) và bắn `ChatEvent(type = "PREVIEW", message = updatedMessage)` tới `/topic/trips/{tripId}/chat` (áp dụng cho các tin gần nhất có `link_url_hash = urlHash`).

---

## 6. Frontend (`frontend/src/`)

### 6.1 Files & Dependencies
- Dependency mới (C1): `@stomp/stompjs` (~13 KB gzipped).
- `types/chat.ts`: mirror 1:1 `ChatDtos`, bổ sung 3 mã lỗi mới vào `types/api.ts`.
- `api/chat.ts`: các hàm REST gọi `/trips/{tripId}/messages`, `/messages/{id}`, `/trips/{tripId}/messages/read`, `/trips/{tripId}/messages/unread`, và C2 (`/chat-images`, `/messages/{id}/images/{index}` dạng `blob`).
- `lib/chatSocket.ts`: singleton quản lý kết nối STOMP tới `VITE_WS_URL`:
  - Lấy access token từ `lib/token.ts` gắn vào STOMP `CONNECT` header.
  - Exponential backoff reconnect (1s → 2s → 4s → ... → 30s).
  - Nếu socket đóng hoặc lỗi auth khi token sắp/đã hết hạn → gọi `refreshSession()` (`lib/session.ts`) trước khi reconnect.
- `hooks/useChat.ts`:
  - `useInfiniteQuery` với key `tripKeys.chat(tripId)` (dưới `detail(tripId)`), **`refetchInterval: false`** khi WS đang nối.
  - Nhận event `NEW`/`EDITED`/`DELETED`/`PREVIEW` từ socket để cập nhật trực tiếp React Query cache (đồng thời giữ `cancelQueries` theo chuẩn chống race condition khi mutate).
  - Khi WS reconnect thành công → gọi `GET ?after={latestId}` để bù tin nhắn rớt trong lúc mất mạng.
  - Fallback polling: nếu WS mất kết nối quá ngưỡng hoặc bị server từ chối vì đầy → tự poll `?after=` mỗi **5 giây** khi user đang đứng ở tab Chat.
- `hooks/useChatUnread.ts`: key `tripKeys.chatUnread(tripId)`, poll mỗi **60 giây** khi user ở tab khác; set về `0` khi mở tab Chat và gọi `PUT /read`.
- `components/chat/`: `ChatTab.tsx`, `MessageList.tsx`, `MessageBubble.tsx`, `MessageInput.tsx`, và C2 (`LinkPreviewCard.tsx`, `ChatImages.tsx`, `ChatImageViewer.tsx`).
- `pages/TripDetailPage.tsx`: thêm `'chat'` vào `TAB_VALUES`, thêm tab **"Chat"** kèm badge số chưa đọc.

### 6.2 Quy chuẩn giao diện (khớp Design System `ui-slop-audit.md`)
- Dùng semantic tokens (`primary`, `primary-strong`, `surface`, `rounded-surface`, `shadow-*`, `text-2xs`), **không** dùng `dark:`, `rounded-[...]`, `text-[Npx]`.
- Khung chat responsive mobile-first: chiều cao khớp viewport (`h-[calc(100dvh-...)]` / `100svh`), ô nhập dính đáy không bị bàn phím ảo che; danh sách tin đặt trong vùng cuộn độc lập để không làm hỏng `sticky` tab bar của trang.
- Bong bóng chat:
  - Tin của mình bên phải (nền `primary` / chữ tương phản đạt chuẩn), tin người khác bên trái kèm avatar + tên + nhãn `(đã rời nhóm)` nếu `senderLeft`.
  - Gộp nhóm các tin liên tiếp cùng người gửi trong vòng 5 phút.
  - Vạch ngăn theo ngày ("Hôm nay", "Hôm qua", "29/11") và vạch phân cách "Tin nhắn chưa đọc".
- Cuộn thông minh:
  - Lần đầu mở tab: nhảy tới tin chưa đọc đầu tiên (nếu có) hoặc cuối danh sách.
  - Đang kéo lên đọc tin cũ mà có tin mới → giữ nguyên vị trí, hiện nút nổi `↓ N tin mới`.
  - Cuộn chạm đỉnh → tải thêm 50 tin cũ (`?before=`) và bảo toàn scroll offset.
- Gửi/sửa/xóa:
  - Desktop: `Enter` gửi, `Shift+Enter` xuống dòng; Mobile: `Enter` xuống dòng, bấm nút Gửi.
  - Optimistic UI với `clientId`: hiện ngay trạng thái "Đang gửi", lỗi thì hiện nút "Gửi lại".
  - Menu hành động (nút `⋯` trên desktop, nhấn giữ trên mobile) tuân thủ kích thước chạm `touch-target`: Sao chép, Sửa (trong 15 phút), Xóa.
- Chỉ báo `"<Tên> đang nhập…"` tối đa 5 giây sau event `TYPING` cuối.
- Dải trạng thái nhỏ "Đang kết nối lại…" khi mất WS (vẫn gửi được qua REST).
- **C2:** `LinkPreviewCard` (skeleton khi `PENDING`, thẻ 16:9 `object-cover` khi `OK`, thẻ domain gọn khi `EMPTY`), `ChatImages` (grid 1–4 ảnh load qua Blob URL + `URL.revokeObjectURL` khi unmount, bấm để mở viewer & lưu về máy).

---

## 7. Cấu hình & Triển khai

### 7.1 Cấu hình Backend (`application.yml` & `.env*.example`)
```yaml
app:
  chat:
    enabled: ${CHAT_ENABLED:true}
    max-connections: ${CHAT_MAX_CONNECTIONS:300}
    max-connections-per-user: ${CHAT_MAX_CONNECTIONS_PER_USER:5}
    edit-window-minutes: ${CHAT_EDIT_WINDOW_MINUTES:15}
    link-preview-enabled: ${CHAT_LINK_PREVIEW_ENABLED:true}
```
- Bổ sung vào `.env.example`, `backend/.env.example`, `.env.prod.example`, `docker-compose.prod.yml` nếu cần override ở production.
- **Nginx trên host VPS** cần bổ sung block proxy cho `/ws/` (người vận hành cấu hình trên server):
```nginx
location /ws/ {
    proxy_pass http://127.0.0.1:8080;
    proxy_http_version 1.1;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection "upgrade";
    proxy_set_header Host $host;
    proxy_read_timeout 1h;
}
```
- FE: `VITE_WS_URL` (tùy chọn; mặc định suy ra từ `VITE_API_BASE_URL`: `https://.../api/v1` → `wss://.../ws/chat`).

---

## 8. Kế hoạch kiểm thử

| Hạng mục | Nội dung kiểm tra |
|---|---|
| Unit `ChatRateLimiterTest` | 10 tin/10s, 60 tin/5 phút; hết cửa sổ gửi lại bình thường; dọn entry hết hạn không phình bộ nhớ |
| Unit `SafeUrlTest` *(C2)* | Chặn IP nội bộ (v4/v6/số nguyên/hex), `localhost`, port lạ, `file:`, `user@host`, DNS trả IP nội bộ, redirect sang IP nội bộ |
| Unit `LinkExtractorTest` *(C2)* | Tách URL đầu tiên, bỏ dấu câu cuối, chuẩn hóa bỏ `utm_*`/`fbclid`, bỏ qua `javascript:`/`data:` |
| Unit `OpenGraphParserTest` *(C2)* | Parse `og:*`, fallback `<title>`/`meta description`, cắt độ dài an toàn, HTML lỗi không ném exception |
| Integration `ChatIntegrationTest` | Gửi/nhận, cursor pagination `before`/`after` theo `id`, `VIEWER` nhắn được, ngoài nhóm `403`, rate limit `429` |
| Integration (Edit/Delete/Read/Leave) | Sửa trong 15 phút OK, quá 15 phút `409 MESSAGE_EDIT_EXPIRED`, sửa tin người khác `403`, `OWNER` xóa được tin người khác, tin xóa trả `body = null`, `unreadCount` không tính tin mình & tin đã xóa, `read` không giảm, rời nhóm giữ tin với `senderLeft = true`, xóa chuyến `204` |
| Integration WebSocket (`WebSocketStompClient`) | Thiếu/sai token → từ chối `CONNECT`; sai `Origin` → từ chối handshake; `SUBSCRIBE` chuyến không thuộc → lỗi; gửi tin qua REST → subscriber nhận `NEW`; `MemberLeft` & `logoutAll` → đóng session WS; `SEND` tới đích lạ → từ chối |
| Integration *(C2)* | Gắn `imageKey` chuyến khác → từ chối; người ngoài tải ảnh → `403`; xóa tin / xóa chuyến → gọi `StorageService.deletePrivate` sau commit; mock HTTP fetch link preview cập nhật `link_previews` & phát `PREVIEW` |
| Thủ công (2 trình duyệt + mobile) | Chat realtime 2 tab/2 user; tắt mạng bật lại bù tin không sót; quá 15 phút token tự refresh và reconnect WS; mobile bàn phím không che ô nhập |

---

## 9. Ghi chú triển khai C1 (contract đã chốt)

**Backend** (`com.tripplanner.chat`, migration `V16__trip_chat.sql`):
- `ChatController` (REST), `ChatService`, `TripMessage` + `TripMessageRepository` (cursor theo `id`; `markRead` là `INSERT … ON DUPLICATE KEY UPDATE last_read_id = GREATEST(…)` nên không bao giờ lùi), `ChatRateLimiter` (thuần, LRU 1000 người), `ChatBroadcaster` (phát **sau commit**; lấy `SimpMessagingTemplate` qua `ObjectProvider`, nên `CHAT_ENABLED=false` vẫn chạy được REST).
- `chat/ws`: `ChatWebSocketConfig` (`@ConditionalOnProperty app.chat.enabled`, endpoint `/ws/chat` không SockJS, `setAllowedOrigins` = CORS origins, simple broker `/topic`, heartbeat 25 s bằng scheduler riêng), `ChatChannelInterceptor` (CONNECT: Bearer JWT → `ChatPrincipal`; SUBSCRIBE: chỉ `/topic/trips/{id}/chat` + VIEWER; SEND: chỉ `/app/trips/{id}/typing` và phải đang nghe chuyến đó; khung khác → đóng phiên), `ChatSessionRegistry` (giới hạn 300 / 5 kết nối, đóng 4001 token hết hạn, 4003 bị loại khỏi nhóm, 4004 đăng xuất mọi thiết bị), `ChatSessionEvents` (quét token hết hạn mỗi 30 s; `MemberLeft` AFTER_COMMIT; `UserLoggedOutAll` do `AuthService.logoutAll` phát), `ChatTypingController` (mỗi người mỗi chuyến tối đa 1 lần / 2 s).
- Sự kiện WebSocket là **một bản cho cả phòng**: `mine`/`canEdit`/`canDelete` luôn `false`, FE tự tính (`lib/chat.ts` `messagePermissions`). Phản hồi REST thì tính theo người gọi.
- `SecurityConfig` cho qua `/ws/**` ở tầng HTTP; xác thực nằm ở khung STOMP CONNECT.

**Frontend:**
- Lệch nhẹ so với mục 6.1: không có singleton `lib/chatSocket.ts`; kết nối nằm trong `hooks/useChatSocket.ts` và chỉ sống khi tab Chat đang mở (Radix unmount tab ẩn), nên mỗi tab trình duyệt có tối đa 1 kết nối. `useChatUnread` / `useMarkChatRead` nằm chung `hooks/useChat.ts`. Component: `ChatTab`, `MessageBubble` (+ `PendingBubble`), `ChatComposer` (danh sách tin nằm trong `ChatTab`).
- Token: `beforeConnect` dùng token trong bộ nhớ nếu còn > 30 s, không thì `refreshSession()`. Server đóng 4001 → nối lại với token mới; 4003/4004 hoặc lỗi STOMP → dừng hẳn và chuyển sang hỏi `?after=` mỗi 5 s (dải cảnh báo vàng).
- Menu tin là nút `⋮` luôn hiện mờ (không làm nhấn giữ trên mobile). Link trong tin được tách bằng `linkify` và render bằng React (`rel="noopener noreferrer nofollow"`), không bao giờ dùng HTML.
- Tab "Chat" đứng sau "Tổng quan", `?tab=chat`; chấm số chưa đọc poll 60 s khi đang ở tab khác.

**Kiểm chứng:** backend 315 test pass, 1 skip (thêm `ChatRateLimiterTest`, `ChatSessionRegistryTest`, `ChatIntegrationTest`, `ChatWebSocketIntegrationTest` chạy server thật ở cổng ngẫu nhiên). FE build + lint sạch. Đã chạy thử trên trình duyệt ở 360px và 1280px: chấm chưa đọc, vạch "Tin chưa đọc", gửi bằng Enter, tin người khác hiện qua WebSocket sau 100–210 ms, không tràn ngang.

**Chưa kiểm chứng:** qua nginx thật trên VPS (cần block `location /ws/` ở mục 7.1), mạng chập chờn trên điện thoại thật, token hết hạn giữa chừng (15 phút) trong trình duyệt.

---

## 10. Ghi chú triển khai C2 (contract đã chốt)

**Lệch / bổ sung so với mục 2–5:**
- `V17__chat_attachments.sql` thêm `UNIQUE (file_key)` cho `trip_message_images`: một ảnh chỉ gắn được vào một tin, kể cả khi hai yêu cầu gửi cùng lúc.
- Key ảnh do server sinh có kèm kích thước: `chat/{tripId}/{uuid}_{w}x{h}.{ext}` (kích thước đọc từ header ảnh bằng lớp thuần `ImageDimensions`, không giải mã ảnh, không dùng ImageIO). Lúc gửi tin, server chỉ nhận key khớp đúng mẫu này của đúng chuyến, object phải tồn tại (`StorageService.existsPrivate`) và chưa gắn vào tin nào; sai thì `400 BAD_REQUEST` chung một câu (không lộ lý do).
- `StorageService` thêm `existsPrivate` và `listPrivate(prefix)` (job 03:40 dọn ảnh `chat/` quá 24 giờ không thuộc tin nào).
- Tải ảnh chat dùng chung ngưỡng 10 / 10 giây, 60 / 5 phút với gửi tin (bộ đếm riêng).
- **HTTP client:** JDK `HttpClient` không cho chọn IP kết nối mà vẫn giữ SNI / Host, nên tự viết `SafeHttpClient` (HTTP/1.1, `Connection: close`, chunked, gzip có giới hạn) mở socket thẳng tới IP đã qua `SafeUrl`, TLS vẫn kiểm chứng chỉ theo tên miền gốc. Không thêm thư viện ngoài Jsoup.
- `SafeUrl` chặn thêm: tên `localhost` / `*.local` / `*.internal`, IPv4-mapped, NAT64 (`64:ff9b::/96`), 6to4 (`2002::/16`, kiểm IPv4 bên trong), Teredo, dải tài liệu / benchmark, `240/4`.
- Không tải được thumbnail (gif / avif / svg, quá 1 MB) thì vẫn `OK` với chữ, không có ảnh. Trang không có tiêu đề / mô tả / ảnh → `EMPTY`.
- Hàng đợi tải 20 việc, đầy thì bỏ qua (dòng PENDING tự thành FAILED sau 2 phút như mục 5.2).
- Sửa tin: tách link lại từ nội dung mới (bỏ link thì `link = null`). Xóa tin: bỏ link, xóa dòng ảnh và object sau commit.
- PREVIEW phát cho tối đa 20 tin trong 24 giờ gần nhất có cùng `link_url_hash` (có thể ở nhiều chuyến).

**Frontend:** `ChatComposer` có nút ảnh (tối đa 4, nén `lib/imageCompress.ts`, tải lên ngay và hiện % ; đang tải thì chưa cho gửi), `ChatImages` (lưới 1–4 ảnh, ảnh đơn giữ tỉ lệ 3:4..16:9, bấm mở khung xem lớn + "Lưu ảnh"), `LinkPreviewCard` (khung xương khi PENDING, ảnh 16:9 + nút play cho YouTube/TikTok khi OK, thẻ gọn tên trang khi EMPTY/FAILED; `referrerPolicy="no-referrer"`). Ảnh riêng tư tải bằng `useChatImage` (Blob, cache 5 phút) + `lib/objectUrl.ts` (object URL đếm tham chiếu: thu hồi ngay trong cleanup của effect làm hỏng ảnh dưới StrictMode).

**Kiểm chứng:** backend 368 test pass, 1 skip (thêm `SafeUrlTest`, `LinkParsingTest`, `ImageDimensionsTest`, `ChatAttachmentIntegrationTest`). FE build + lint sạch. Chạy thật với MinIO và mạng thật: YouTube → OK + ảnh `i.ytimg.com`; Wikipedia, GitHub → OK, thumbnail lưu vào `link-thumb/`; `http://127.0.0.1:8099/…`, `http://169.254.169.254/…` và `http://localtest.me/` (tên miền trỏ về 127.0.0.1) → FAILED; TikTok → EMPTY (oEmbed không trả ảnh, đúng như mục 5.2). Trình duyệt 360px: chọn 2 ảnh, gửi kèm chữ, ảnh hiện cho người khác, mở xem lớn được, không tràn ngang.

**Chưa kiểm chứng:** link TikTok có trả `thumbnail_url` (chưa gặp), ảnh HEIC từ iPhone thật (nén ở client đổi sang WebP/JPEG; trình duyệt không đọc được HEIC thì báo lỗi), job dọn ảnh 03:40 trên MinIO thật (đã test bằng mock).
