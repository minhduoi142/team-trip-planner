package com.tripplanner.notification;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripplanner.config.AppProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * API duy nhất để ghi dòng outbox. Ghi bằng JdbcTemplate (lỗi SQL trên MySQL không đánh dấu transaction nghiệp vụ là
 * rollback-only như lỗi JPA) và <b>bắt mọi lỗi</b>: thông báo hỏng không được làm hỏng thao tác chính.
 */
@Slf4j
@Component
public class NotificationOutbox {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    /** Chờ bao lâu trước khi gửi (gộp nhiều sự kiện vào 1 email). 0 = gửi ở lượt quét kế tiếp. */
    private final long delaySeconds;

    public NotificationOutbox(JdbcTemplate jdbc, ObjectMapper objectMapper, Clock clock, AppProperties properties) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.delaySeconds = Math.max(0, properties.notifications().delayMinutes()) * 60L;
    }

    /**
     * @param sendAfter null = now + {@code app.notifications.delay-minutes}
     * @param dedupKey  khoá idempotent vĩnh viễn: đã có thì bỏ qua (INSERT IGNORE)
     */
    public record NewNotification(long userId, Long tripId, NotificationType type, Map<String, ?> payload,
                                  String dedupKey, String coalesceKey, Instant sendAfter,
                                  NotificationMedium medium, Instant expiresAt) {

        /** Email, không hết hạn (các sự kiện N2 như cũ). */
        public NewNotification(long userId, Long tripId, NotificationType type, Map<String, ?> payload,
                               String dedupKey, String coalesceKey, Instant sendAfter) {
            this(userId, tripId, type, payload, dedupKey, coalesceKey, sendAfter, NotificationMedium.EMAIL, null);
        }

        public NewNotification {
            if (medium == null) {
                medium = NotificationMedium.EMAIL;
            }
        }

        public NewNotification withMedium(NotificationMedium other) {
            return new NewNotification(userId, tripId, type, payload, dedupKey, coalesceKey, sendAfter, other,
                    expiresAt);
        }
    }

    /** @return true nếu đã chèn dòng mới (false: trùng dedup_key hoặc lỗi đã được log) */
    public boolean enqueue(NewNotification n) {
        try {
            Instant now = clock.instant();
            Instant sendAfter = n.sendAfter() != null ? n.sendAfter()
                    : now.plusSeconds(delaySeconds);
            int inserted = jdbc.update("""
                            INSERT IGNORE INTO notifications
                                (user_id, trip_id, type, medium, payload, dedup_key, coalesce_key, status, send_after,
                                 expires_at, attempts, created_at, updated_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, 0, ?, ?)
                            """,
                    n.userId(), n.tripId(), n.type().name(), n.medium().name(),
                    objectMapper.writeValueAsString(n.payload()), n.dedupKey(), n.coalesceKey(), Db.utc(sendAfter),
                    n.expiresAt() == null ? null : Db.utc(n.expiresAt()), Db.utc(now), Db.utc(now));
            return inserted > 0;
        } catch (JsonProcessingException | RuntimeException e) {
            log.error("Không ghi được thông báo {} cho user {}: {}", n.type(), n.userId(), e.getMessage(), e);
            return false;
        }
    }

    // ---------------------------------------------------------------- gộp / huỷ trong cửa sổ chờ (N2)
    // Các hàm dưới ném lỗi bình thường; NotificationEventListener bọc toàn bộ trong try/catch.

    /** Dòng PENDING cùng coalesce_key của 1 người. */
    public record PendingRef(long id, NotificationType type) {
    }

    /** Mọi đường gửi, mới nhất trước. */
    public List<PendingRef> findPending(String coalesceKey, long userId) {
        return jdbc.query("""
                        SELECT id, type FROM notifications
                        WHERE coalesce_key = ? AND user_id = ? AND status = 'PENDING'
                        ORDER BY id DESC
                        """,
                (rs, i) -> new PendingRef(rs.getLong("id"), NotificationType.valueOf(rs.getString("type"))),
                coalesceKey, userId);
    }

    /** Một đường gửi, mới nhất trước (gộp/huỷ email và push độc lập với nhau). */
    public List<PendingRef> findPending(String coalesceKey, long userId, NotificationMedium medium) {
        return jdbc.query("""
                        SELECT id, type FROM notifications
                        WHERE coalesce_key = ? AND user_id = ? AND medium = ? AND status = 'PENDING'
                        ORDER BY id DESC
                        """,
                (rs, i) -> new PendingRef(rs.getLong("id"), NotificationType.valueOf(rs.getString("type"))),
                coalesceKey, userId, medium.name());
    }

    /** Người này đã từng nhận (email hoặc thông báo điện thoại) về cùng coalesce_key chưa. */
    public boolean wasSent(String coalesceKey, long userId) {
        Boolean sent = jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM notifications
                                      WHERE coalesce_key = ? AND user_id = ? AND status = 'SENT')
                        """,
                Boolean.class, coalesceKey, userId);
        return Boolean.TRUE.equals(sent);
    }

    /** Như {@link #wasSent(String, long)} nhưng chỉ xét 1 đường gửi. */
    public boolean wasSent(String coalesceKey, long userId, NotificationMedium medium) {
        Boolean sent = jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM notifications
                                      WHERE coalesce_key = ? AND user_id = ? AND medium = ? AND status = 'SENT')
                        """,
                Boolean.class, coalesceKey, userId, medium.name());
        return Boolean.TRUE.equals(sent);
    }

    /** Dòng PENDING mới nhất cùng coalesce_key của 1 người trên 1 đường gửi, kèm payload (gộp tin chat). */
    public record PendingPayload(long id, JsonNode payload) {
    }

    public Optional<PendingPayload> findPendingPayload(String coalesceKey, long userId, NotificationMedium medium) {
        List<PendingPayload> rows = jdbc.query("""
                        SELECT id, payload FROM notifications
                        WHERE coalesce_key = ? AND user_id = ? AND medium = ? AND status = 'PENDING'
                        ORDER BY id DESC LIMIT 1
                        """,
                (rs, i) -> {
                    try {
                        return new PendingPayload(rs.getLong("id"), objectMapper.readTree(rs.getString("payload")));
                    } catch (JsonProcessingException e) {
                        throw new IllegalStateException("Payload thông báo hỏng", e);
                    }
                },
                coalesceKey, userId, medium.name());
        return rows.stream().findFirst();
    }

    /** Lần gần nhất một dòng cùng coalesce_key của người này đã được gửi / đang gửi (null = chưa có). */
    public Instant lastDispatchedAt(String coalesceKey, long userId, NotificationMedium medium) {
        LocalDateTime last = jdbc.queryForObject("""
                        SELECT MAX(updated_at) FROM notifications
                        WHERE coalesce_key = ? AND user_id = ? AND medium = ? AND status IN ('SENT', 'SENDING')
                        """,
                LocalDateTime.class, coalesceKey, userId, medium.name());
        return last == null ? null : Db.instant(last);
    }

    /** Ghi đè payload của dòng còn PENDING (giữ type và send_after: không kéo dài cửa sổ chờ). */
    public void updatePayload(long id, Map<String, ?> payload) {
        try {
            jdbc.update("UPDATE notifications SET payload = ?, updated_at = ? WHERE id = ? AND status = 'PENDING'",
                    objectMapper.writeValueAsString(payload), Db.utc(clock.instant()), id);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Payload không chuyển được sang JSON", e);
        }
    }

    public void cancel(Collection<Long> ids, String reason) {
        for (Long id : ids) {
            jdbc.update("""
                            UPDATE notifications SET status = 'CANCELLED', last_error = ?, updated_at = ?
                            WHERE id = ? AND status = 'PENDING'
                            """,
                    reason, Db.utc(clock.instant()), id);
        }
    }

    /** Huỷ mọi dòng PENDING cùng coalesce_key của 1 người. */
    public void cancelPending(String coalesceKey, long userId, String reason) {
        cancel(findPending(coalesceKey, userId).stream().map(PendingRef::id).toList(), reason);
    }

    /** Tắt thông báo 1 chuyến: huỷ các dòng (email + push) đang chờ của người đó trong chuyến (trừ YOU_WERE_REMOVED). */
    public int cancelPendingForTrip(long userId, long tripId, String reason) {
        return jdbc.update("""
                        UPDATE notifications SET status = 'CANCELLED', last_error = ?, updated_at = ?
                        WHERE user_id = ? AND trip_id = ? AND status = 'PENDING' AND type <> 'YOU_WERE_REMOVED'
                        """,
                reason, Db.utc(clock.instant()), userId, tripId);
    }
}
