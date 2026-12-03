# SDD – PWA + Web Push: thông báo trên điện thoại, bản tin hằng ngày (đếm ngược / nhắc chốt ngày)

**Dự án:** Team Trip Planner
**Phụ thuộc:** Thông báo email N1–N3 (`docs/sdd-email-notifications.md`: outbox `notifications`, `NotificationDispatcher`, `NotificationAudience`, `CountdownJob`, tùy chọn và tắt theo chuyến), lịch rảnh (`AvailabilityService`, `AvailabilitySuggester`), chat (`docs/sdd-trip-chat.md`, chỉ cho đợt P3)
**Trạng thái:** **P1 + P2 đã code** (04/12/2026): backend `mvnw test` xanh, FE `build`/`lint`/`format:check` xanh. **Chưa thử trên máy thật** (§8.3: Android, iPhone, nhận push lúc khoá màn hình). P3 (chat) chưa làm. Các mục ⚠ phải thử trên máy thật trước khi chốt.
**Migration:** `V19__web_push_daily_brief.sql` (nếu tính năng gọi nhóm làm trước thì đánh số lại)

| Đợt | Nội dung | Kết quả nghiệm thu |
|---|---|---|
| **P1: Cài được như app (PWA)** | Manifest, biểu tượng, service worker tối giản, hướng dẫn "Thêm vào Màn hình chính" (iPhone) và nút "Cài ứng dụng" (Android) | Android Chrome hiện nút cài; iPhone thêm vào Màn hình chính, mở toàn màn hình, có biểu tượng Trip Planner, đăng nhập dùng bình thường |
| **P2: Web Push + bản tin hằng ngày** | Bật thông báo theo thiết bị; **mỗi sáng 08:00** đẩy thông báo + gửi email **đếm ngược** cho chuyến đã chốt ngày và **nhắc chốt ngày** cho chuyến chưa chốt; các sự kiện đang gửi email (thành viên, chi tiêu) cũng đẩy lên điện thoại | Đóng hẳn web, khóa màn hình điện thoại: 08:00 nhận "⏳ Còn 5 ngày · Đà Lạt" và "📅 Phú Quốc chưa chốt ngày · đang chờ Mai, Lan"; chạm vào mở đúng chuyến, đúng tab. Hộp thư có **1 email "Bản tin sáng"** gom mọi chuyến |
| **P3: Đẩy tin chat** | Tin nhắn mới được đẩy lên điện thoại, gộp theo chuyến | Đang không mở chat: 4 tin liên tiếp → 1–2 thông báo "Mai: ok 22h nhé · và 3 tin khác"; đang mở đúng phòng chat thì không bị đẩy |

Tuân theo `AGENT_RULE.md`: BE trước, FE types copy 1:1, `mvnw test` và `npm run build` phải xanh.

---

## 1. Bối cảnh & mục tiêu

### 1.1 Hiện tại
- Thông báo chỉ có **email** (outbox `notifications` + `NotificationDispatcher`, Gmail SMTP, giới hạn `NOTIFY_DAILY_LIMIT` = 400/ngày).
- Email đếm ngược chỉ gửi ở **4 mốc D-7, D-3, D-1, D-0** (`CountdownMilestones`), mỗi chuyến một email riêng.
- Chuyến **chưa chốt ngày** không có nhắc nhở nào. Nhóm hay quên điền lịch rảnh, Trưởng nhóm phải đi nhắc từng người.
- Web chưa phải PWA: không có manifest, không có service worker, không cài được lên màn hình chính.
- Điện thoại chỉ biết có gì mới khi người dùng tự mở web.

### 1.2 Mục tiêu
1. **Điện thoại nhận thông báo khi không mở web**, trên cả Android và iPhone.
2. **Mỗi ngày** nhắc nhóm về chuyến đi qua cả thông báo và email:
   - Chuyến **đã chốt ngày**: đếm ngược "còn N ngày", kèm việc cần làm.
   - Chuyến **chưa chốt ngày**: báo nhóm chưa chốt, ai chưa điền lịch rảnh, khung ngày đang tốt nhất.
3. **Không spam:**
   - Tối đa **1 email "Bản tin sáng"** mỗi người mỗi ngày, gom mọi chuyến.
   - Mỗi chuyến tối đa 1 thông báo hằng ngày.
   - Nhóm bỏ dở thì tự giảm tần suất rồi dừng.
   - Ai cũng tắt được từng loại, theo email hoặc theo điện thoại.
4. **0 đồng, không thêm thư viện backend, nhẹ cho VPS 1 GB.** Dịch vụ đẩy của Google, Apple và Mozilla miễn phí, không cần tài khoản Firebase.
5. **Riêng tư:**
   - Nội dung thông báo được mã hóa đầu-cuối.
   - Đăng xuất thì thiết bị ngừng nhận.
   - Máy dùng chung không lộ thông báo của người khác.

### 1.3 Quyết định
| # | Vấn đề | Quyết định | Ghi chú |
|---|---|---|---|
| Q1 | Công nghệ đẩy | **Web Push chuẩn** (VAPID RFC 8292 + mã hóa RFC 8291), **không** dùng Firebase SDK | Chrome đi qua FCM, Safari qua APNs, Firefox qua Mozilla, Edge qua WNS. Backend chỉ POST tới endpoint trình duyệt cấp |
| Q2 | Thư viện backend | **Không thêm.** Ký VAPID ES256 bằng Nimbus có sẵn; mã hóa bằng JDK (ECDH P-256, HKDF-SHA256, AES-128-GCM) | Thư viện `web-push` Java kéo theo BouncyCastle + Apache HttpClient, nặng không cần thiết |
| Q3 | Đi chung hệ thống email? | **Có.** Thêm cột `medium` (EMAIL / PUSH) vào outbox `notifications`. Một sự kiện tạo tối đa 2 dòng, mỗi dòng gửi và thử lại độc lập | Dùng lại sẵn dedup, coalesce, tùy chọn, tắt theo chuyến, thử lại, dọn dẹp |
| Q4 | Đếm ngược | **Push hằng ngày từ lúc chốt ngày tới D-0.** Email (O1 đã chốt): hằng ngày trong **30 ngày cuối** (`NOTIFY_COUNTDOWN_EMAIL_DAILY_DAYS`, 0 = luôn hằng ngày), trước đó mỗi tuần 1 lần (n chia hết cho 7), cộng các mốc 7-3-1-0. Mỗi người chọn được "Email đếm ngược: Hằng ngày / Chỉ các mốc 7-3-1-0" | Mặc định Hằng ngày. `CountdownSchedule` (thuần) |
| Q5 | Nhắc chốt ngày | **Hằng ngày** cho chuyến chưa chốt có ≥ 2 thành viên. Nội dung **riêng từng người** (chưa điền / đang chờ ai / Trưởng nhóm: đủ người để chốt). Tự giảm xuống hằng tuần khi nhóm im ắng 14 ngày, dừng sau 60 ngày | §3.2 |
| Q6 | Email hằng ngày | **Một email "Bản tin sáng" mỗi người mỗi ngày**, gom đếm ngược + nhắc chốt ngày của mọi chuyến. Hết ngày chưa gửi được thì bỏ, không gửi bản tin cũ | Tiết kiệm hạn mức Gmail, đỡ phiền |
| Q7 | Giờ gửi | **08:00 giờ VN** (cron hiện có `NOTIFY_COUNTDOWN_CRON`), server khởi động muộn thì gửi bù | |
| Q8 | Xin quyền | **Chỉ khi người dùng bấm nút**, không bao giờ tự bật hộp xin quyền | Từ chối một lần là web không hỏi lại được nữa |
| Q9 | Service worker | **Viết tay, chỉ xử lý `push` / `notificationclick`, không cache trang** ở đợt này | Tránh lỗi kẹt bản web cũ sau deploy. Chrome không còn bắt buộc `fetch` handler để cài được |
| Q10 | Chat (P3) | **Gộp theo chuyến**: tối đa 1 thông báo mỗi 30 giây mỗi chuyến; không đẩy nếu đang mở đúng phòng chat; có tùy chọn ẩn nội dung | |

### 1.4 Ngoài phạm vi
- Ứng dụng native (App Store, CH Play), đổ chuông toàn màn hình kiểu cuộc gọi.
- Chạy offline, cache dữ liệu (để đợt sau; service worker đã sẵn chỗ để thêm).
- Bản tin trong lúc đang đi ("Hôm nay ngày 2/4: …"), xem câu hỏi O3.
- Người dùng tự chọn giờ nhận bản tin (O4).
- Thông báo "đang gọi nhóm": làm cùng tính năng gọi, dùng lại hạ tầng của SDD này.
- Thay Gmail SMTP bằng dịch vụ gửi mail khác (chỉ cần khi người dùng vượt khoảng 350, §3.4).

### 1.5 Ràng buộc nền tảng (đã kiểm khi viết SDD)
| | Android | iPhone / iPad |
|---|---|---|
| Hỗ trợ | Chrome, Edge, Firefox, Samsung Internet | **iOS / iPadOS 16.4+**, chỉ khi web đã được **thêm vào Màn hình chính** và mở từ biểu tượng đó |
| Đã đóng web / khóa màn hình | Nhận được | Nhận được |
| Nút hành động trong thông báo | Có | ⚠ Không hỗ trợ; chạm thông báo thì mở trang |
| Push im lặng | Không (Chrome bắt buộc `userVisibleOnly`) | Không. **Mỗi push phải hiện thông báo**, nếu không Safari thu hồi quyền |
| Rủi ro riêng | Xiaomi, Oppo, Vivo, Realme tắt Chrome chạy nền, thông báo có thể trễ → cần hướng dẫn tắt tối ưu pin | Bản cài trên Màn hình chính có **bộ nhớ riêng** với Safari → phải đăng nhập lại một lần trong app |
| Cần HTTPS | Có (production đã có) | Có |

---

## 2. Thuật ngữ

| Thuật ngữ | Nghĩa |
|---|---|
| PWA | Web cài được như app: có biểu tượng, mở toàn màn hình, có service worker |
| Service worker (SW) | Script chạy nền của trình duyệt, được đánh thức khi có push dù web đã đóng |
| Đăng ký push (subscription) | Bộ `endpoint` (URL của dịch vụ đẩy) + khóa `p256dh` + `auth` mà trình duyệt cấp cho **một** thiết bị/trình duyệt |
| VAPID | Cặp khóa ECDSA P-256 của server. Khóa công khai đưa cho trình duyệt lúc đăng ký; khóa bí mật ký JWT mỗi lần gửi, để dịch vụ đẩy biết push đến từ đúng server |
| Medium | Đường gửi của một dòng outbox: `EMAIL` hoặc `PUSH` |
| Bản tin sáng | Email 08:00 gom các mục đếm ngược + nhắc chốt ngày của mọi chuyến của một người |
| D-n | Còn n ngày tới `start_date` (giờ VN). D-0 là ngày khởi hành |

---

## 3. Luật nghiệp vụ

### 3.1 Đếm ngược hằng ngày (chuyến đã chốt ngày)
- **Chuyến nhận:** `start_date` từ hôm nay tới tối đa `countdown-max-days` (365) ngày nữa.
- **Người nhận:** mọi thành viên qua bộ lọc tùy chọn và tắt chuyến.
- **Push:** mỗi ngày, D-n bất kỳ.
- **Email:**
  - Người chọn "Hằng ngày" (mặc định): mỗi ngày.
  - Người chọn "Chỉ các mốc": khi n thuộc `countdown-days` (7, 3, 1, 0), giống hiện nay.

**Nội dung theo mức** (`CountdownLevel`, thuần, có unit test):

| n | Mức | Push | Email (khối của chuyến trong bản tin) |
|---|---|---|---|
| 0 | `TODAY` | "🎒 Hôm nay lên đường · Đà Lạt" · "06:30 Tập trung bến xe Miền Đông · Dress code Trắng – be" | Như email D-0 hiện nay: lịch ngày 1, dress code, thời tiết, checklist của bạn |
| 1–3 | `SOON` | "🌤️ Còn 2 ngày · Đà Lạt" · thời tiết ngày 1 hoặc việc chưa xong | Như email D-3/D-1 hiện nay |
| 4–16 | `WEEKS` | "⏳ Còn 9 ngày · Đà Lạt" · "Bạn còn 3 việc chưa xong, 6 món chưa xếp vali" | Ngày đi, dự báo nếu có, tối đa 3 việc của bạn, hành lý chưa xếp |
| > 16 | `FAR` | "⏳ Còn 42 ngày · Đà Lạt" · một gợi ý việc nên làm (§3.3) | Một dòng: còn N ngày + gợi ý |

Nội dung được chụp vào `payload` lúc tạo, như `CountdownContentBuilder` hiện nay, và mở rộng thêm `level`, `todos`, `hint`.

### 3.2 Nhắc chốt ngày (chuyến chưa chốt)

**Chuyến được nhắc:**
- `start_date IS NULL`.
- Có ≥ 2 thành viên.
- Tạo từ trước hôm nay, để không nhắc ngay ngày tạo.

**Tần suất** (`ReminderCadence.decide(today, createdAt, lastActivity, plannedStart, plannedEnd)` → `DAILY | WEEKLY | FINAL | STOP`, thuần, có unit test):

| Điều kiện | Kết quả |
|---|---|
| Có khoảng ngày dự kiến và `planned_end_date < today` | `FINAL` đúng 1 lần, chỉ cho Trưởng nhóm: "Khoảng ngày dự kiến đã qua, cập nhật lại khoảng ngày hoặc chốt ngày". Sau đó `STOP` |
| `lastActivity` cách hôm nay > 60 ngày | `STOP` |
| `lastActivity` cách hôm nay > 14 ngày | `WEEKLY`: chỉ gửi vào thứ Hai |
| Còn lại | `DAILY` |

- `lastActivity` = muộn nhất trong: `trips.updated_at`, `MAX(member_availabilities.updated_at)`, `MAX(trip_messages.created_at)`, `MAX(trip_members.joined_at)`.
- `FINAL` chống trùng bằng `dedup_key = DRF:{tripId}:{userId}:{plannedEnd}`. Đổi khoảng ngày rồi hết hạn lại thì được nhắc lại.

**Nội dung riêng từng người** (`DateReminderContent`, thuần). Dữ liệu tính một lần cho chuyến:
- Số người đã điền (có ít nhất 1 ngày trong khoảng khảo sát).
- Danh sách người chưa điền.
- Khung tốt nhất từ `AvailabilitySuggester` (tính như `AvailabilityService.buildMatrix`, chỉ tính các ngày từ hôm nay).

| Người nhận | Push | Email |
|---|---|---|
| Chưa điền lịch rảnh | "📅 Đà Lạt chưa chốt ngày" · "Bạn chưa điền lịch rảnh – mất 1 phút thôi" | + nút "Điền lịch rảnh" (`?tab=availability`) |
| Đã điền, còn người chưa điền | "📅 Đà Lạt chưa chốt ngày" · "5/8 người đã điền · đang chờ Mai, Lan, Vy" | + khung tốt nhất hiện tại |
| Trưởng nhóm, khung tốt nhất có ≥ `ready-ratio` (70%) thành viên rảnh (AVAILABLE) | "✅ Đà Lạt đủ người để chốt" · "13–15/12: 7/8 người rảnh · Chốt ngay" | + nút "Chốt ngày" |
| Chuyến **chưa có khoảng ngày dự kiến** (`NO_RANGE`) | Chỉ Trưởng nhóm: "📅 Đà Lạt chưa có khoảng ngày dự kiến" · "Đặt khoảng ngày để mọi người điền lịch rảnh" | Như push. Các thành viên khác không nhận, vì chưa có gì để điền |
| Khoảng ngày còn lại < số ngày đi (`RANGE_TOO_SHORT`) | Chỉ Trưởng nhóm, như dòng `FINAL` | |

Danh sách "đang chờ" hiện tối đa 3 tên, sau đó "và 2 người khác". Tên lấy từ `display_name`.

### 3.3 Gợi ý việc nên làm (đếm ngược, mức `FAR` / `WEEKS`)
Lấy mục đầu tiên còn đúng, theo thứ tự (`CountdownHints`, thuần):
1. ~~Bạn còn khoản cần chuyển trả~~ (**bỏ khi code**: tính số dư cần cả bảng chi tiêu + quỹ, không hợp với job JDBC nhẹ; có thể thêm sau).
2. Bạn có việc checklist được giao chưa xong → "Bạn còn 2 việc: Đặt xe, Mua sim".
3. Chưa có lịch trình ngày nào → "Nhóm chưa có lịch trình, thêm vài địa điểm nhé".
4. Còn ≤ 16 ngày và có hành lý chưa xếp → "6 món chưa xếp vào vali".
5. Không có gì → "Còn N ngày nữa thôi!".

### 3.4 Email và hạn mức Gmail
- Một người tối đa **1 bản tin sáng mỗi ngày**, cộng các email sự kiện như hiện nay.
- Bản tin hết hạn lúc **23:59 cùng ngày (giờ VN)**: dispatcher gặp dòng đã hết hạn thì đánh `SKIPPED` ("expired").
- Với `NOTIFY_DAILY_LIMIT=400`, bản tin an toàn tới khoảng **350 người** có chuyến đang hoạt động. Vượt mức đó cần đổi sang dịch vụ gửi mail khác (ngoài phạm vi). Log cảnh báo khi số bản tin trong ngày > 80% hạn mức.
- Tần suất cao làm tăng nguy cơ bị người nhận đánh dấu spam, ảnh hưởng mọi email của hệ thống. Vì vậy:
  - Có nút "Chỉ nhận các mốc" trong email.
  - Có `List-Unsubscribe` một chạm (đã có) theo đúng loại.
  - Nhắc chốt ngày tự giảm tần suất.

---

## 4. Dữ liệu

### 4.1 Migration `V19__web_push_daily_brief.sql`

```sql
-- PWA + Web Push + bản tin hằng ngày (docs/sdd-pwa-push.md).

-- 1) Đăng ký push: mỗi dòng = 1 trình duyệt trên 1 thiết bị. endpoint dài (FCM ~200, Apple ~300 ký tự)
--    nên UNIQUE trên SHA-256 của nó. Một endpoint chỉ thuộc 1 user: người khác đăng nhập trên cùng máy thì
--    upsert chuyển dòng sang người mới (§5.3).
CREATE TABLE push_subscriptions (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    user_id          BIGINT        NOT NULL,
    endpoint         VARCHAR(1024) NOT NULL,
    endpoint_hash    CHAR(64)      NOT NULL,
    p256dh           VARCHAR(100)  NOT NULL,   -- base64url của điểm P-256 không nén (65 byte → 87 ký tự)
    auth_secret      VARCHAR(32)   NOT NULL,   -- base64url 16 byte → 22 ký tự
    device_label     VARCHAR(60)   NOT NULL,   -- "iPhone · Safari", suy ra từ User-Agent lúc đăng ký
    created_at       DATETIME(6)   NOT NULL,
    last_seen_at     DATETIME(6)   NOT NULL,   -- FE gọi lại mỗi lần mở app
    last_success_at  DATETIME(6)   NULL,
    CONSTRAINT pk_push_subscriptions PRIMARY KEY (id),
    CONSTRAINT uq_push_subscriptions_endpoint UNIQUE (endpoint_hash),
    CONSTRAINT fk_push_subscriptions_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    INDEX idx_push_subscriptions_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 2) Outbox: mỗi dòng có đường gửi riêng; dòng hằng ngày có hạn dùng.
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

-- 3) Tuỳ chọn: thêm loại "nhắc chốt ngày", tần suất email đếm ngược, và các công tắc cho điện thoại.
--    Không có dòng = mọi thứ bật (như cũ). push_enabled bật sẵn vô hại: chưa đăng ký thiết bị thì không có gì để gửi.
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
```

Ghi chú:
- `DROP CHECK` cần MySQL ≥ 8.0.19; local và production đều 8.0.44.
- `dedup_key` của dòng PUSH thêm tiền tố `P:` (ví dụ `P:CD:12:5:2026-12-20:16`), nên email và push của cùng một sự kiện không đụng nhau ở `uq_notifications_dedup`.
- `coalesce_key` không đổi. `CoalescePlanner` sửa hoặc hủy cả hai dòng email và push của cùng khoản chi, đúng ý muốn.
- `push_subscriptions` cascade từ `users`; `notifications` đã cascade từ `users` và `trips`. `TripService.delete` và `removeMembership` không cần sửa.
- Bảng `push_subscriptions` không chứa bí mật của server. `p256dh`/`auth` là khóa của trình duyệt, chỉ dùng để mã hóa gửi tới chính trình duyệt đó.

### 4.2 Loại thông báo
| Type | Category | Email | Push | TTL push | Ghi chú |
|---|---|---|---|---|---|
| `COUNTDOWN` | COUNTDOWN | Bản tin sáng | ✔ | 12 giờ | Hằng ngày (§3.1) |
| `DATE_REMINDER` | PLANNING | Bản tin sáng | ✔ | 12 giờ | §3.2 |
| `DATE_REMINDER_FINAL` | PLANNING | Bản tin sáng | ✔ | 24 giờ | Chỉ Trưởng nhóm, 1 lần |
| `MEMBER_*`, `YOU_WERE_REMOVED` | MEMBER | Email tóm tắt (như cũ) | ✔ | 24 giờ | |
| `EXPENSE_*`, `SETTLEMENT_*` | EXPENSE | Email tóm tắt (như cũ) | ✔ | 24 giờ | |
| `CHAT_MESSAGES` (P3) | CHAT | ✘ | ✔ | 1 giờ | Gộp theo chuyến |

`NotificationChannel` (gom email) đổi thành `DAILY` (bản tin sáng: `COUNTDOWN`, `DATE_REMINDER*`) và `DIGEST` (còn lại). Bản tin gom theo **người nhận**, không theo chuyến (§5.6).

---

## 5. Backend

### 5.1 Package
| Class | Vai trò |
|---|---|
| `push/VapidKeys` | Đọc `PUSH_VAPID_PUBLIC_KEY` / `PUSH_VAPID_PRIVATE_KEY` (base64url), kiểm cặp khóa khớp lúc khởi động |
| `push/VapidSigner` (thuần) | JWT ES256 `{aud, exp, sub}` bằng Nimbus `ECDSASigner`; cache theo `aud` 1 giờ |
| `push/WebPushEncryption` (thuần) | RFC 8291 `aes128gcm`: ECDH với `p256dh`, HKDF với `auth`, AES-128-GCM, một record. Unit test bằng **vector mẫu RFC 8291 §5** |
| `push/PushEndpointPolicy` (thuần) | Chỉ cho endpoint `https` thuộc danh sách host dịch vụ đẩy (§6.2) |
| `push/WebPushSender` (interface) + `HttpWebPushSender` | POST tới endpoint qua `RestClient` + JDK client; trả `Delivered / Gone / Retry(after) / Rejected`. `IntegrationTest` mock interface này |
| `push/PushSubscriptionService`, `PushController` | Đăng ký, liệt kê, xóa thiết bị, gửi thử |
| `push/PushPayloadBuilder` (thuần) | Từ dòng outbox → JSON ≤ 3 KB (`title`, `body`, `url`, `tag`), xử lý "ẩn nội dung" |
| `push/PushDispatcher` | Quét dòng `medium = PUSH`, gửi tới mọi thiết bị của người nhận, thử lại hoặc dọn |
| `notification/daily/DailyBriefJob` | **Thay `CountdownJob`**: 08:00 + gửi bù khi khởi động; tạo dòng đếm ngược và nhắc chốt ngày cho cả hai medium |
| `notification/daily/CountdownLevel`, `CountdownHints`, `ReminderCadence`, `DateReminderContent` (thuần) | Luật §3 |
| `notification/daily/DateReminderDataLoader` | JDBC: số người đã điền, người chưa điền, khung tốt nhất, `lastActivity` |
| `notification/NotificationAudience` | Nạp thêm tùy chọn push và "có thiết bị không"; `canReceive(userId, type, medium)` |
| `notification/NotificationDispatcher` | Chỉ quét `medium = EMAIL`; gom bản tin theo người; bỏ dòng hết hạn |

Không thêm dependency: `com.nimbusds.jose` có sẵn; `java.security` (`KeyAgreement "ECDH"`, `KeyPairGenerator "EC"`), `javax.crypto` (`Mac HmacSHA256`, `AES/GCM/NoPadding`) có trong JDK 21.

### 5.2 Gửi một push (`HttpWebPushSender`)
```
POST {endpoint}
Authorization: vapid t=<JWT ES256: aud=<scheme://host của endpoint>, exp=now+12h, sub=<PUSH_VAPID_SUBJECT>>, k=<VAPID public key>
Content-Encoding: aes128gcm
Content-Type: application/octet-stream
TTL: <giây, theo bảng §4.2>
Urgency: normal | high        (chat, nhắc việc hằng ngày: normal; về sau "đang gọi": high)
Topic: d12 | c12              (≤ 32 ký tự base64url: push mới cùng topic thay push cũ chưa tới máy)
<body đã mã hóa ≤ 4096 byte>
```

| Phản hồi | Xử lý |
|---|---|
| 201 / 202 | `Delivered`; cập nhật `last_success_at` |
| 404 / 410 | `Gone`: **xóa đăng ký** (người dùng đã gỡ app hoặc thu hồi quyền) |
| 429, 5xx, timeout | `Retry` (đọc `Retry-After` nếu có) |
| 400, 403, 413 | `Rejected`: log mức ERROR (mã lỗi + host, không log endpoint đầy đủ). 403 thường do khóa VAPID sai |

Timeout: kết nối 3 giây, đọc 5 giây.

### 5.3 API đăng ký (`/api/v1/push`, cần đăng nhập)
| Method | Path | Mô tả |
|---|---|---|
| GET | `/push/config` | `{ enabled, vapidPublicKey }`. `enabled=false` khi thiếu khóa VAPID hoặc `PUSH_ENABLED=false` |
| PUT | `/push/subscriptions` | Upsert theo `endpoint_hash`. Body `{ endpoint, keys: { p256dh, auth } }`. Endpoint đã thuộc người khác thì chuyển sang người hiện tại (máy dùng chung). Tối đa 10 thiết bị/người, vượt thì xóa thiết bị lâu không thấy nhất. Trả `PushDeviceResponse` |
| GET | `/push/subscriptions` | Thiết bị của tôi: `[{ id, deviceLabel, createdAt, lastSeenAt, lastSuccessAt }]` |
| DELETE | `/push/subscriptions/{id}` | Chỉ thiết bị của mình; của người khác → 404 `PUSH_DEVICE_NOT_FOUND` |
| POST | `/push/test` | Gửi ngay (đồng bộ, không qua outbox) một thông báo thử tới mọi thiết bị của tôi; 3 lần/phút. Trả số thiết bị nhận thành công |

Kiểm tra đầu vào:
- `endpoint` ≤ 1024 ký tự và qua `PushEndpointPolicy`.
- `p256dh` giải mã được thành đúng 65 byte, byte đầu `0x04`, và là điểm nằm trên đường cong P-256 (dựng `ECPublicKey` thành công).
- `auth` giải mã được thành đúng 16 byte.
- Sai → 400 `INVALID_PUSH_SUBSCRIPTION`.

Vòng đời:
- `UserLoggedOutAll` → xóa **mọi** đăng ký của người đó (listener sau commit).
- Đăng xuất một thiết bị: FE gọi DELETE trước khi xóa token (§7.4).
- Xóa tài khoản → CASCADE.

### 5.4 Bộ lọc người nhận
`Snapshot.canReceive(userId, type, medium)`:

**EMAIL:**
- Như cũ: có `notify_email`, `email_enabled`, bật đúng category (thêm `planning_enabled`), không tắt chuyến (trừ `YOU_WERE_REMOVED`).
- `COUNTDOWN` thêm điều kiện: `countdown_email_daily` hoặc hôm nay là mốc.

**PUSH:**
- Có ít nhất 1 thiết bị.
- `push_enabled`.
- Bật `push_<category>_enabled`.
- Không tắt chuyến.

Không đủ điều kiện thì **không tạo dòng**. Dispatcher kiểm lại lúc gửi, vì người dùng có thể đổi tùy chọn giữa lúc tạo và lúc gửi.

### 5.5 `DailyBriefJob` (thay `CountdownJob`)
- Lịch giữ nguyên: `@Scheduled(cron = countdown-cron, zone = Asia/Ho_Chi_Minh)` + `catchUpOnStartup`. Dùng lại `isPastTodaysRun` và tên config cũ để không phải đổi `.env`.
- `runFor(today)` (public để test), mỗi chuyến chạy trong `try/catch` riêng, như hiện nay:
  1. **Đếm ngược:** `SELECT … FROM trips WHERE start_date BETWEEN :today AND :today + countdown-max-days`. Nạp thời tiết qua `WeatherService.tripWeatherForSystem` chỉ khi n ≤ 16, vì xa hơn không có dự báo.
     - Dòng email: `dedup_key = CD:{trip}:{user}:{start}:{n}` (giữ định dạng cũ, chạy lại trong ngày không trùng).
     - Dòng push: `dedup_key = P:CD:…`.
  2. **Nhắc chốt ngày:** `SELECT … FROM trips WHERE start_date IS NULL AND created_at < :todayStartUtc` + số thành viên ≥ 2. `DateReminderDataLoader` tính dữ liệu một lần mỗi chuyến → `ReminderCadence` → tạo dòng.
     - `dedup_key = DR:{trip}:{user}:{today}` và `P:DR:…`.
     - Dòng `FINAL` dùng `DRF:{trip}:{user}:{plannedEnd}`.
- Mọi dòng hằng ngày: `send_after = now`, `expires_at = 23:59:59.999 hôm nay giờ VN` (lưu UTC qua `Db.utc`).
- Job không chạy trong transaction dài: đọc từng chuyến bằng JDBC, gọi thời tiết ngoài transaction (như `CountdownJob`).
- Chi phí: với khoảng 50 chuyến đang hoạt động thì cỡ vài trăm câu SQL nhỏ mỗi sáng.

### 5.6 Email: gom bản tin theo người (`NotificationDispatcher`)
- Câu claim thêm `medium = 'EMAIL'`. Khóa nhóm:
  - `(user_id, trip_id, DIGEST)` cho sự kiện (như cũ).
  - `(user_id, DAILY)` cho bản tin: mọi dòng `COUNTDOWN`/`DATE_REMINDER*` đến hạn của người đó đi chung **một email**.
- Dòng `expires_at < now` → `SKIPPED` ("expired") trước khi gửi.
- `sentEmailsToday` chỉ đếm `medium = 'EMAIL'`.
- Template mới `daily.html|.txt`:
  - Tiêu đề lấy mục gấp nhất, ví dụ "☀️ Hôm nay lên đường: Đà Lạt" hoặc "⏳ Còn 5 ngày tới Đà Lạt · 1 chuyến chưa chốt ngày".
  - Thân: các chuyến đã chốt xếp theo ngày đi, tiếp theo là các chuyến chưa chốt.
  - Mỗi chuyến là một fragment: tách từ `countdown.html` hiện có cho mức `TODAY`/`SOON`, viết thêm fragment ngắn cho `WEEKS`/`FAR` và cho nhắc chốt ngày.
  - Chân email: "Chỉ nhận các mốc 7-3-1-0" (link tới cài đặt), "Tắt nhắc chốt ngày", "Tắt email chuyến này", `List-Unsubscribe` theo category của mục đầu.
- `countdown.html` cũ bỏ khi bản tin chạy ổn. `NotificationMailBuilder.group` rẽ nhánh theo channel.

### 5.7 `PushDispatcher`
- Chạy mỗi `PUSH_DISPATCH_INTERVAL_MS` (mặc định 3.000 ms). Bỏ qua khi `scheduler-enabled=false`; test gọi `runOnce()`.
- Mỗi vòng:
  1. Trả dòng `SENDING` kẹt > 10 phút về `PENDING`.
  2. Claim tối đa 100 dòng `medium='PUSH' AND status='PENDING' AND send_after <= now` bằng `FOR UPDATE SKIP LOCKED`, đặt `SENDING`.
  3. Mỗi dòng:
     - Hết hạn → `SKIPPED`.
     - Kiểm lại tùy chọn và tắt chuyến → `SKIPPED` nếu không còn hợp lệ.
     - `PushPayloadBuilder` → gửi tuần tự tới từng thiết bị của người nhận.
  4. Kết quả của dòng:

| Tình huống | Kết quả |
|---|---|
| ≥ 1 thiết bị `Delivered` | `SENT` (thiết bị `Retry` lần này bỏ qua, chấp nhận vì push là gửi "cố gắng hết sức") |
| Tất cả `Gone` / không còn thiết bị | `SKIPPED` ("no device") |
| Có `Retry`, không thiết bị nào nhận | `PENDING` + `RetryPolicy` (1/5/15/60 phút), quá 5 lần → `FAILED`. Không thử lại quá `expires_at` hay quá TTL |
| Chỉ toàn `Rejected` | `FAILED` |

- Không có hạn mức theo ngày như Gmail. Giới hạn an toàn: tối đa 50 push/người/ngày (log cảnh báo, bỏ phần vượt), chặn vòng lặp bug.
- Gửi tuần tự trên luồng scheduler là đủ: mỗi push khoảng 100–300 ms, 100 dòng × 1–2 thiết bị ≈ dưới 1 phút trong trường hợp xấu nhất lúc 08:00.

### 5.8 Payload push (giải mã ra trong service worker)
```json
{
  "v": 1,
  "uid": 42,                         // để SW kiểm máy đang đăng nhập đúng người (§6.3)
  "tag": "daily-12",                 // cùng tag → thông báo mới thay thông báo cũ trên máy
  "title": "⏳ Còn 5 ngày · Đà Lạt",
  "body": "Bạn còn 3 việc chưa xong, 6 món chưa xếp vali",
  "url": "/trips/12?tab=checklist",  // chỉ đường dẫn tương đối trong app, SW tự ghép origin
  "ts": 1765155600000
}
```
- `push_hide_content=true`: `title` = tên chuyến, `body` = câu chung ("Có cập nhật mới", "3 tin nhắn mới").
- Tiêu đề ≤ 60 ký tự, `body` ≤ 140 ký tự, cắt bằng `…` theo code point (không cắt đôi emoji).
- `url` theo loại:

| Loại | `url` |
|---|---|
| Đếm ngược | `?tab=itinerary` (D-0, D-1) hoặc `?tab=checklist` |
| Nhắc chốt ngày | `?tab=availability` |
| Chi tiêu | `?tab=expenses` |
| Chat | `?tab=chat` |

### 5.9 Đẩy tin chat (P3)
- `ChatService.send` phát `ChatMessagePosted(tripId, messageId, senderId, senderName, preview, imageCount)`.
- `NotificationEventListener` (BEFORE_COMMIT, nuốt mọi lỗi như hiện nay) tạo dòng `CHAT_MESSAGES` medium PUSH cho mỗi thành viên trừ người gửi, với `coalesce_key = CHAT:{tripId}`:
  - Đã có dòng `PENDING` cùng khóa của người đó → cập nhật payload (`count + 1`, người gửi và preview mới nhất), giữ `send_after`.
  - Chưa có → tạo mới với `send_after = max(now, lần đẩy chat gần nhất của chuyến cho người đó + 30 giây)`. Tin đầu tiên đi ngay, các tin sau gộp lại.
- **Bỏ qua người đang mở đúng phòng chat:** thêm `ChatSessionRegistry.isUserSubscribed(userId, tripId)`. FE tự đóng socket chat khi tab bị ẩn quá 20 giây (mở lại thì nối lại + lấy bù `?after=`, đã có), nên người đã chuyển app vẫn nhận push.
- Payload: "Mai: ok 22h nhé" / "Mai: [2 ảnh]" / "Mai: ok 22h nhé · và 3 tin khác". Tag `chat-{tripId}`, Topic `c{tripId}`.

### 5.10 Mã lỗi mới (thêm vào `ErrorCode` **và** `frontend/src/types/api.ts`)
| Code | HTTP | `detail` |
|---|---|---|
| `PUSH_DISABLED` | 503 | Máy chủ chưa bật thông báo đẩy. |
| `INVALID_PUSH_SUBSCRIPTION` | 400 | Đăng ký thông báo của trình duyệt không hợp lệ. |
| `PUSH_DEVICE_NOT_FOUND` | 404 | Không tìm thấy thiết bị. |
| `PUSH_RATE_LIMITED` | 429 | Bạn thao tác quá nhanh, thử lại sau ít phút. |

### 5.11 Cấu hình
```yaml
app:
  notifications:
    # (giữ nguyên các khoá cũ)
    countdown-days: ${NOTIFY_COUNTDOWN_DAYS:7,3,1,0}      # mốc cho người chọn "Chỉ các mốc"
    countdown-cron: ${NOTIFY_COUNTDOWN_CRON:0 0 8 * * *}  # giờ bản tin sáng
    countdown-max-days: 365
    reminder:
      enabled: ${NOTIFY_DATE_REMINDER_ENABLED:true}
      weekly-after-idle-days: 14
      stop-after-idle-days: 60
      weekly-day: MONDAY
      ready-ratio: 0.7
  push:
    enabled: ${PUSH_ENABLED:true}
    vapid-public-key: ${PUSH_VAPID_PUBLIC_KEY:}
    vapid-private-key: ${PUSH_VAPID_PRIVATE_KEY:}
    vapid-subject: ${PUSH_VAPID_SUBJECT:${FRONTEND_URL:http://localhost:5173}}   # mailto:… hoặc https://…
    allowed-hosts: ${PUSH_ALLOWED_HOSTS:fcm.googleapis.com,updates.push.services.mozilla.com,web.push.apple.com,*.push.apple.com,*.notify.windows.com}
    dispatch-interval-ms: ${PUSH_DISPATCH_INTERVAL_MS:3000}
    max-devices-per-user: 10
    max-per-user-per-day: 50
    connect-timeout-ms: 3000
    read-timeout-ms: 5000
    chat-coalesce-seconds: 30
```
- Thiếu khóa VAPID → `push.enabled` coi như false: `GET /push/config` trả `enabled=false`, FE ẩn mọi nút, job không tạo dòng PUSH.
- **Tạo khóa một lần:** `npx web-push generate-vapid-keys`, hoặc lớp tiện ích `VapidKeyGenerator` trong test scope (`./mvnw -q exec:java …`, ghi trong `backend/.env.example`).
- ⚠ Apple có nhận `sub` dạng `https://` không, hay bắt buộc `mailto:`: thử thật. Nếu phải dùng `mailto:` thì dùng một hộp thư liên hệ chung, không dùng email cá nhân.

---

## 6. Bảo mật & quyền riêng tư

### 6.1 Ai được gì
- Mỗi người chỉ thấy, sửa, xóa thiết bị của mình. Thiết bị người khác → 404.
- Push chỉ gửi cho thành viên hiện tại của chuyến: người nhận lấy từ `trip_members` lúc tạo dòng, và dispatcher kiểm lại.

### 6.2 SSRF: endpoint do trình duyệt gửi lên
Backend sẽ POST tới URL do client cung cấp, nên phải chặn mọi URL không phải dịch vụ đẩy:
- Chỉ `https`, cổng mặc định, không userinfo.
- Host khớp chính xác hoặc khớp wildcard một cấp trong `allowed-hosts`.
- Kiểm cả lúc đăng ký lẫn lúc gửi, vì danh sách host có thể bị thu hẹp sau này.
- ⚠ Xác minh host thực tế của Samsung Internet và Opera Android (dự kiến dùng FCM) và Edge (`*.notify.windows.com`). Gặp host lạ thì log `INFO` để bổ sung, không tự cho qua.

### 6.3 Máy dùng chung và đăng xuất
- FE lưu `uid` đang đăng nhập trong IndexedDB (SW đọc được).
- SW nhận push có `uid` khác hoặc không có ai đăng nhập → hiện thông báo chung "Trip Planner có cập nhật mới" (iOS bắt buộc phải hiện thứ gì đó), không hiện nội dung, rồi tự hủy đăng ký.
- Đăng xuất thường: FE `DELETE /push/subscriptions/{id}`, gọi `subscription.unsubscribe()`, xóa `uid`, rồi mới xóa token.
- "Đăng xuất mọi thiết bị": backend xóa mọi đăng ký của người đó.

### 6.4 Nội dung
- Payload được **mã hóa đầu-cuối** (RFC 8291). Google, Apple, Mozilla chỉ thấy kích thước và thời điểm.
- Không bao giờ đưa token, số tài khoản ngân hàng, số tiền chi tiết của người khác hay link tài liệu riêng tư vào payload.
- Số tiền xuất hiện chỉ là phần của chính người nhận ("Bạn còn nợ nhóm 350.000 ₫").
- Màn hình khóa: tùy chọn "Ẩn nội dung" (§5.8).

### 6.5 Khóa VAPID
- Khóa bí mật chỉ nằm trong `.env` backend.
- **Đổi khóa** làm mọi đăng ký cũ vô hiệu (dịch vụ đẩy trả 403). FE lưu khóa công khai đã dùng; khi `GET /push/config` trả khóa khác thì tự hủy và đăng ký lại lần mở app kế tiếp. Backend xóa đăng ký bị 403 liên tục 3 lần.

### 6.6 Log
Không log endpoint đầy đủ (chỉ host + 8 ký tự đầu của `endpoint_hash`), không log `p256dh`/`auth`/JWT VAPID, không log nội dung payload.

---

## 7. Frontend

### 7.1 P1: PWA
**Thêm file:**

| File | Nội dung |
|---|---|
| `public/manifest.webmanifest` | Xem mẫu dưới |
| `public/icons/icon-192.png`, `icon-512.png` | Vẽ lại từ `favicon.svg` trên nền màu chủ đạo |
| `public/icons/icon-maskable-512.png` | Như trên, chừa vùng an toàn 80% |
| `public/icons/apple-touch-icon.png` | 180×180, không trong suốt |
| `public/icons/badge-72.png` | Một màu, nền trong suốt; Android dùng cho icon nhỏ trên thanh trạng thái |
| `public/sw.js` | Viết tay, không qua bundler, khoảng 80 dòng (§7.2) |

Mẫu manifest:
```json
{
  "id": "/",
  "name": "Trip Planner – Lên kèo đi chơi cùng cả nhóm",
  "short_name": "Trip Planner",
  "lang": "vi",
  "start_url": "/trips?source=pwa",
  "scope": "/",
  "display": "standalone",
  "background_color": "<màu nền kem của app>",
  "theme_color": "#e65d76",
  "icons": [
    { "src": "/icons/icon-192.png", "sizes": "192x192", "type": "image/png" },
    { "src": "/icons/icon-512.png", "sizes": "512x512", "type": "image/png" },
    { "src": "/icons/icon-maskable-512.png", "sizes": "512x512", "type": "image/png", "purpose": "maskable" }
  ]
}
```

**Sửa `index.html`:**
- `<link rel="manifest" href="/manifest.webmanifest">`
- `<link rel="apple-touch-icon" href="/icons/apple-touch-icon.png">`
- `<meta name="apple-mobile-web-app-title" content="Trip Planner">`
- `<meta name="apple-mobile-web-app-status-bar-style" content="default">`

**Sửa `frontend/nginx.conf`:**
- `location = /sw.js` và `location = /manifest.webmanifest` dùng `Cache-Control: no-cache`, để SW mới có hiệu lực ngay sau deploy.
- Thêm `types { application/manifest+json webmanifest; }`.
- `/icons/` cache 7 ngày.

**`lib/pwa.ts`:**
- `registerServiceWorker()`: chỉ chạy bản build production, hoặc dev khi `VITE_SW_DEV=true`. Gọi `navigator.serviceWorker.register('/sw.js', { scope: '/' })` sau sự kiện `load`.
- `isStandalone()`: `matchMedia('(display-mode: standalone)')` hoặc `navigator.standalone`.
- `platform()`: `ios-safari`, `ios-other`, `android`, `desktop`.

**Cài đặt:**
- `InstallAppCard` trong hồ sơ, tab Thông báo.
- Thêm một banner đóng được trên `/trips` cho điện thoại chưa cài. Bấm đóng thì ẩn 30 ngày (`localStorage tp.installDismissedAt`).
  - **Android, desktop Chrome/Edge:** bắt `beforeinstallprompt` → nút "Cài ứng dụng".
  - **iPhone:** bảng hướng dẫn 3 bước có hình:
    1. Bấm nút Chia sẻ.
    2. Chọn "Thêm vào MH chính".
    3. Mở Trip Planner từ màn hình chính.
  - Kèm câu "Cần iOS 16.4 trở lên để nhận thông báo".

**Giao diện khi mở toàn màn hình:**
- Header và các thanh dính đáy thêm `padding` theo `env(safe-area-inset-*)`. `viewport-fit=cover` đã có.
- Kiểm trên iPhone có tai thỏ.

**Đăng nhập trong app đã cài trên iOS:**
- Bộ nhớ tách khỏi Safari nên phải đăng nhập lại một lần; cookie `tp_rt` (`SameSite=Strict`, `Path=/api/v1/auth`) hoạt động bình thường.
- ⚠ Kiểm nút Google trong chế độ standalone trên iOS: popup có thể mở sang Safari. Nếu lỗi thì trong app đã cài chỉ hiện đăng nhập bằng mật khẩu, kèm ghi chú.

### 7.2 `public/sw.js`
```
install  → self.skipWaiting()
activate → clients.claim()
(không có fetch handler: không cache gì ở P1)

push:
  data = event.data?.json()
  uid  = đọc IndexedDB 'tp' / 'session' / 'uid'
  nếu !data hoặc data.uid !== uid → showNotification('Trip Planner', { body: 'Có cập nhật mới', tag: 'generic' })
                                     + registration.pushManager.getSubscription() → unsubscribe()
  ngược lại → showNotification(data.title, {
                 body, tag, renotify: tag.startsWith('chat-'), icon: '/icons/icon-192.png',
                 badge: '/icons/badge-72.png', timestamp: data.ts, data: { url: data.url } })
              + navigator.setAppBadge?.()        (số đỏ trên biểu tượng, nơi hỗ trợ)

notificationclick:
  close(); url = new URL(data.url, self.location.origin)   // chỉ cùng origin
  tìm cửa sổ app đang mở → focus() + navigate(url); không có → clients.openWindow(url)
```
Mọi bước đều `event.waitUntil(...)`.

`pushsubscriptionchange`: không xử lý trong SW, vì SW không có token đăng nhập. Mỗi lần mở app, FE gọi `getSubscription()` và PUT lại (upsert), nên đăng ký đổi endpoint sẽ tự cập nhật ở lần mở app kế tiếp.

### 7.3 P2: Bật thông báo
- `types/push.ts` copy 1:1 DTO.
- `api/push.ts`.
- `hooks/usePush.ts`:
  - `usePushConfig` (không hỏi định kỳ).
  - `usePushDevices`.
  - `useEnablePush`: xin quyền → `pushManager.subscribe({ userVisibleOnly: true, applicationServerKey })` → PUT → lưu `id` thiết bị + khóa VAPID vào `localStorage` và `uid` vào IndexedDB.
  - `useDisablePush`.
  - `useTestPush`.
- `lib/pushState.ts`: tính trạng thái thiết bị này:

| Trạng thái | Hiển thị |
|---|---|
| `unsupported` | "Trình duyệt này không hỗ trợ thông báo" |
| `needs-install` | iOS chưa cài → hướng dẫn §7.1 |
| `default` | Nút **"Bật thông báo trên thiết bị này"** |
| `denied` | Hướng dẫn mở lại quyền theo trình duyệt |
| `subscribed` | "Đang bật" + "Gửi thử" + "Tắt" |

- **Hồ sơ → Thông báo** (`NotificationSection`) đổi thành:
  1. Thẻ **"Thiết bị này"** (trạng thái trên) + danh sách "Thiết bị đã bật" (xóa từng cái).
  2. **Bảng tùy chọn**: hàng là loại, cột là **Email | Điện thoại**:

| Loại | Email | Điện thoại |
|---|---|---|
| Đếm ngược hằng ngày | ✔ | ✔ |
| Nhắc chốt ngày | ✔ | ✔ |
| Thành viên | ✔ | ✔ |
| Chi tiêu | ✔ | ✔ |
| Tin nhắn chat (P3) | – | ✔ |

  3. "Email đếm ngược: **Hằng ngày** / Chỉ các mốc 7-3-1-0" (`ChoiceChips`).
  4. "Ẩn nội dung trên màn hình khóa" (P3).
  5. Hướng dẫn pin cho Android (thu gọn được): Xiaomi/Redmi (Bảo mật → Tự khởi chạy + Tiết kiệm pin "Không giới hạn" cho Chrome), Oppo/Realme, Vivo, Samsung.
- `PUT /users/me/notification-settings` hiện có: request và response thêm các trường mới. FE types copy 1:1.
- **Mời bật thông báo đúng lúc:** sau khi tạo hoặc tham gia chuyến, và trong tab Lịch rảnh khi chuyến chưa chốt, hiện một thẻ nhỏ "Nhận đếm ngược và nhắc chốt ngày trên điện thoại?" với nút Bật (là thao tác người dùng, nên được phép xin quyền). Đóng thì ẩn 30 ngày.
- Mỗi lần app khởi động và đã đăng nhập: nếu quyền là `granted` thì `getSubscription()`:
  - Có → PUT lại (cập nhật `last_seen_at`).
  - Có nhưng khóa VAPID khác → hủy và đăng ký lại.
  - Không có nhưng `localStorage` ghi là đã bật → đăng ký lại.
- Khi app được mở hoặc focus: `navigator.clearAppBadge?.()`.

### 7.4 Đăng xuất
`AuthProvider.logout()` gọi `disablePushForThisDevice()` trước, với timeout 2 giây để không treo đăng xuất. Mạng lỗi thì vẫn đăng xuất; SW sẽ tự chặn nội dung nhờ kiểm `uid` (§6.3).

### 7.5 P3: Chat
`useChatSocket` đóng kết nối khi `document.visibilityState === 'hidden'` quá 20 giây, và nối lại khi hiện lại (đường lấy bù `?after=` đã có).

---

## 8. Kiểm thử

### 8.1 Unit test (thuần)
- `WebPushEncryptionTest`: tái tạo đúng ciphertext của **RFC 8291 §5** khi cố định khóa tạm và salt; giải mã ngược được; payload > 3.993 byte → lỗi.
- `VapidSignerTest`: verify bằng `ECDSAVerifier` với khóa công khai; `aud` = `scheme://host[:port]` của endpoint; `exp` ≤ 24 giờ; cache theo `aud`.
- `PushEndpointPolicyTest`: FCM, Apple, Mozilla, WNS qua; `http://`, `https://fcm.googleapis.com.evil.com`, IP, userinfo, cổng lạ đều bị chặn.
- `CountdownLevelTest`, `CountdownHintsTest`: ranh giới 0 / 1 / 3 / 4 / 16 / 17; thứ tự ưu tiên gợi ý.
- `ReminderCadenceTest`: `DAILY` → `WEEKLY` (thứ Hai) → `STOP`; `FINAL` khi khoảng dự kiến đã qua; chưa đủ 1 ngày tuổi.
- `DateReminderContentTest`: chưa điền / đang chờ (cắt 3 tên) / Trưởng nhóm đủ người / `NO_RANGE`.
- `PushPayloadBuilderTest`: ≤ 3 KB; cắt theo code point; ẩn nội dung; `url` luôn là đường dẫn tương đối.

### 8.2 Integration (`IntegrationTest`, mock `WebPushSender` và `MailGateway`)
- **Đăng ký:** PUT tạo; PUT lại cùng endpoint cập nhật; người khác PUT cùng endpoint thì chuyển chủ; thiết bị thứ 11 xóa thiết bị cũ nhất; DELETE thiết bị người khác → 404; `logout-all` xóa hết; endpoint lạ → 400.
- **`DailyBriefJob.runFor`** (Clock cố định):
  - Chuyến D-20, 3 thành viên đều có email và thiết bị → 3 dòng EMAIL + 3 dòng PUSH; chạy lại → không thêm.
  - Người chọn "Chỉ các mốc" ở D-20 → chỉ dòng PUSH; ở D-7 → cả hai.
  - Tắt chuyến → 0 dòng. Tắt `push_countdown_enabled` → chỉ EMAIL.
  - Chuyến chưa chốt 3 người, 1 người đã điền → payload đúng từng người. Trưởng nhóm khi khung tốt nhất ≥ 70% → nội dung "đủ người".
  - Không hoạt động 15 ngày → chỉ thứ Hai có dòng. 61 ngày → 0.
  - Khoảng dự kiến đã qua → 1 dòng `DATE_REMINDER_FINAL` cho Trưởng nhóm; chạy hôm sau → 0.
  - Chuyến 1 thành viên → 0.
- **`NotificationDispatcher`:** người có 2 chuyến (một đếm ngược, một chưa chốt) → **1 email** chứa cả hai; dòng hết hạn → `SKIPPED`; dòng PUSH không bị dispatcher email chạm tới; `sentEmailsToday` không đếm PUSH.
- **`PushDispatcher`:**
  - 2 thiết bị (1 `Delivered`, 1 `Gone`) → `SENT` và thiết bị `Gone` bị xóa.
  - Tất cả `Retry` → `PENDING` với `send_after` lùi.
  - Hết hạn → `SKIPPED`.
  - Người dùng tắt push giữa chừng → `SKIPPED`.
- **Sự kiện:** thêm khoản chi → dòng EMAIL và PUSH cho người khác; sửa trong cửa sổ chờ → cả hai cùng được coalesce.
- **(P3)** 5 tin trong 10 giây → 1 dòng đi ngay + 1 dòng gộp "và 3 tin khác"; người đang subscribe phòng chat → không có dòng.
- Cập nhật `CountdownJobIntegrationTest` hiện có cho đúng luật mới (đổi tên thành `DailyBriefJobIntegrationTest`).

### 8.3 Thử tay (bắt buộc trước khi báo xong)
| Thiết bị | Kiểm |
|---|---|
| Android Chrome, **chưa cài** | Bật thông báo → đóng tab → "Gửi thử" từ máy tính → nhận trên màn hình khóa; chạm → mở đúng trang |
| Android đã cài (Xiaomi hoặc Oppo nếu có) | Như trên + bản tin 08:00 (đặt `NOTIFY_COUNTDOWN_CRON` lệch vài phút để thử) + trễ bao lâu khi máy ngủ |
| iPhone iOS 17/18, cài từ Safari | Thêm vào MH chính → đăng nhập → bật → khóa máy → nhận; số đỏ trên biểu tượng; chạm mở đúng tab |
| Máy dùng chung | linh bật thông báo → đăng xuất → mai đăng nhập: push của linh không hiện nội dung |
| Đổi khóa VAPID | Mở app → tự đăng ký lại → nhận được |
| Email | Hộp thư nhận đúng 1 bản tin sáng gom 2 chuyến, hiển thị ổn trên Gmail mobile |

Local: push cần HTTPS, trừ `localhost`. Thử trên điện thoại cần tunnel (`cloudflared tunnel --url http://localhost:5173`) hoặc thử trên bản staging.

---

## 9. Triển khai production
1. Tạo khóa VAPID một lần, đưa vào `.env.prod`: `PUSH_VAPID_PUBLIC_KEY`, `PUSH_VAPID_PRIVATE_KEY`, `PUSH_VAPID_SUBJECT`. **Không đổi khóa** sau khi người dùng đã bật, nếu không mọi người phải mở app lại một lần để đăng ký lại.
2. `docker-compose.prod.yml`: truyền thêm các biến trên.
3. Frontend nginx: các `location` ở §7.1. nginx trên host không cần sửa.
4. Sau deploy:
   - `GET /api/v1/push/config` trả `enabled=true`.
   - Lighthouse / Chrome DevTools → Application → Manifest: không lỗi, "Installable".
   - Gửi thử tới một máy Android và một iPhone.

---

## 10. Danh sách việc

**P1 (khoảng 1 ngày)**
1. Biểu tượng PNG từ `favicon.svg` (192, 512, maskable 512, apple-touch 180, badge 72).
2. `manifest.webmanifest`, thẻ trong `index.html`, `public/sw.js` (chỉ install/activate, chưa có push), `lib/pwa.ts` đăng ký SW.
3. `InstallAppCard` + banner `/trips` + hướng dẫn iOS; safe-area cho chế độ standalone.
4. `frontend/nginx.conf`. `npm run build`, `lint`, `format:check`. Thử cài trên Android và iPhone.

**P2 (khoảng 4–5 ngày)**

5. `V19__web_push_daily_brief.sql`; entity `PushSubscription` + repository; `UserNotificationPrefs` thêm cột.
6. `AppProperties.Push` + `Notifications.reminder` + `application.yml`/`application-test.yml` + file env.
7. `VapidKeys`, `VapidSigner`, `WebPushEncryption`, `PushEndpointPolicy`, `PushPayloadBuilder` + unit test.
8. `WebPushSender`/`HttpWebPushSender`; `PushSubscriptionService`, `PushController` (+ Swagger, rate limit); listener `UserLoggedOutAll`.
9. `NotificationAudience` / `Snapshot.canReceive(…, medium)`; `NotificationOutbox` nhận `medium`, `expires_at`; `NotificationEventListener` tạo thêm dòng PUSH cho sự kiện thành viên / chi tiêu.
10. `CountdownLevel`, `CountdownHints`, `ReminderCadence`, `DateReminderContent`, `DateReminderDataLoader`; `DailyBriefJob` thay `CountdownJob`; `CountdownContentBuilder` mở rộng.
11. `NotificationDispatcher`: lọc medium, gom `DAILY` theo người, bỏ dòng hết hạn; template `daily.html|.txt` + fragment; `PushDispatcher`.
12. `NotificationSettingsService`/DTO thêm trường mới; 4 mã lỗi; `IntegrationTest` thêm `@MockitoBean WebPushSender`; integration test §8.2.
13. FE: `types/push.ts`, `api/push.ts`, `hooks/usePush.ts`, `lib/pushState.ts`; SW thêm `push` / `notificationclick` + kiểm `uid`; `NotificationSection` mới (thiết bị + bảng Email/Điện thoại + tần suất); thẻ mời bật thông báo; đăng xuất tắt push; xóa số đỏ khi mở app.
14. Thử tay §8.3. Cập nhật `CLAUDE.md` (trạng thái + gạch đầu dòng kiến trúc) và `docs/sdd-email-notifications.md` (ghi chú countdown đã thành bản tin hằng ngày).

**P3 (khoảng 1,5 ngày)**

15. `ChatMessagePosted` + listener coalesce 30 giây; `ChatSessionRegistry.isUserSubscribed`; `useChatSocket` đóng khi ẩn 20 giây; tùy chọn ẩn nội dung; test.

---

## 10b. Ghi chú khi code (P1 + P2)
- **Đã chốt O1–O7:** O1 = email hằng ngày 30 ngày cuối, trước đó hằng tuần; O2 cả nhóm; O3 chưa làm; O4 08:00 cố định; O5 hiện nội dung (P3); O6 không nhắc chuyến 1 người; O7 P1 + P2 trước.
- `CountdownJob` đã xoá, thay bằng `notification/daily/DailyBriefJob` (giữ tên config `countdown-cron`, `countdown-days`). Lớp thuần: `CountdownLevel`, `CountdownSchedule`, `CountdownHints`, `CountdownPushText`, `ReminderCadence`, `DateReminderContent` (test `DailyRulesTest`).
- Payload dòng hằng ngày chứa sẵn `pushTitle`/`pushBody`/`pushTab`; `PushPayloadBuilder` chỉ cắt độ dài. Sự kiện thành viên/chi tiêu dùng lại câu của `DigestItemFormatter.singleSubject`.
- Bản tin email: `NotificationMailBuilder.daily()` render từng khối bằng `MailRenderer.renderBody` (`countdown` / `reminder`), khối đầu có ảnh bìa tràn viền, các khối sau dạng `compact`; ghép bằng `daily.html|.txt`. Mỗi khối có link "Tắt email của chuyến này"; footer có "Chỉ nhận email đếm ngược vào các mốc 7-3-1-0" (`/trips?profile=notifications`), "Tắt email đếm ngược", "Tắt nhắc chốt ngày", "Tắt mọi email".
- `push_hide_content` / `push_chat_enabled` có cột nhưng chưa map (P3).
- Biểu tượng PWA vẽ từ logo trong app (`BrandLogo`: máy bay trên nền `#c33d59` = `primary-strong`), không phải `favicon.svg` (logo Vite mặc định).
- Vùng an toàn: tiện ích `pt-safe-top`, `pb-safe-16`, `top-header`, `bottom-safe-4` trong `index.css`.
- `PUSH_VAPID_SUBJECT` để trống → dùng `FRONTEND_URL` (Apple từ chối JWT thiếu `sub`).

## 11. Câu hỏi mở (đã trả lời, xem §10b)
| # | Câu hỏi | Đề xuất mặc định |
|---|---|---|
| O1 | **Email** đếm ngược hằng ngày **ngay từ lúc chốt ngày** (chuyến chốt trước 3 tháng = khoảng 90 email), hay hằng ngày chỉ trong 30 ngày cuối, trước đó hằng tuần? Push vẫn hằng ngày | SDD làm **hằng ngày** theo yêu cầu (mỗi người tự chuyển "Chỉ các mốc" được). Mình khuyên 30 ngày để email không bị đánh dấu spam |
| O2 | Nhắc chốt ngày gửi **cho cả nhóm** hay chỉ người chưa điền + Trưởng nhóm? | Cả nhóm, nội dung riêng từng người (§3.2) |
| O3 | Trong lúc đang đi (sau D-0 tới hết chuyến) có gửi "☀️ Hôm nay ngày 2/4: …" mỗi sáng không? | Chưa, để đợt sau (chỉ cần thêm một mức nội dung) |
| O4 | Giờ gửi cố định 08:00 hay cho mỗi người tự chọn? | Cố định 08:00 |
| O5 | Chat (P3): hiện nội dung tin trên màn hình khóa mặc định, hay ẩn? | Hiện (giống Zalo), có tùy chọn ẩn |
| O6 | Chuyến chỉ có 1 thành viên có nhắc "mời bạn bè vào nhóm" không? | Không nhắc |
| O7 | Có làm P3 (chat) ngay trong đợt này không, hay chỉ P1 + P2? | Làm P1 + P2 trước, P3 ngay sau khi P2 chạy ổn trên máy thật |
