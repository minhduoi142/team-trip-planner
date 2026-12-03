package com.tripplanner.push;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripplanner.config.AppProperties;
import com.tripplanner.notification.Db;
import com.tripplanner.notification.NotificationMedium;
import com.tripplanner.notification.NotificationPreferences;
import com.tripplanner.notification.NotificationStatus;
import com.tripplanner.notification.NotificationType;
import com.tripplanner.notification.RetryPolicy;
import com.tripplanner.notification.UserNotificationPrefs;
import com.tripplanner.push.PushPayloadBuilder.PushContent;
import com.tripplanner.push.WebPushSender.Message;
import com.tripplanner.push.WebPushSender.Result;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Gửi các dòng outbox {@code medium = PUSH} (docs/sdd-pwa-push.md §5.7): mỗi dòng → mọi thiết bị của người nhận.
 * Claim bằng {@code FOR UPDATE SKIP LOCKED}; thiết bị 404/410 bị xoá; không thiết bị nào nhận được mà có lỗi tạm thời
 * thì thử lại theo {@link RetryPolicy}, không quá hạn dùng của dòng.
 */
@Slf4j
@Component
public class PushDispatcher {

    static final Duration STUCK_AFTER = Duration.ofMinutes(10);
    static final int BATCH = 100;
    /** Bị dịch vụ đẩy từ chối (403: thường do đổi khoá VAPID) liên tiếp chừng này lần thì xoá thiết bị. */
    static final int MAX_REJECTIONS = 3;

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final TransactionTemplate tx;
    private final NotificationPreferences preferences;
    private final WebPushSender sender;
    private final VapidKeys keys;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final boolean schedulerEnabled;
    private final int maxPerUserPerDay;
    /** Tin chat gộp 30 giây/chuyến nên có thể nhiều: hạn mức riêng, không lấn hạn mức đếm ngược / chi tiêu. */
    static final int CHAT_MAX_PER_DAY = 300;

    public PushDispatcher(JdbcTemplate jdbc, NamedParameterJdbcTemplate named, TransactionTemplate tx,
                          NotificationPreferences preferences, WebPushSender sender, VapidKeys keys,
                          ObjectMapper objectMapper, Clock clock, AppProperties properties) {
        this.jdbc = jdbc;
        this.named = named;
        this.tx = tx;
        this.preferences = preferences;
        this.sender = sender;
        this.keys = keys;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.schedulerEnabled = properties.notifications().schedulerEnabled();
        this.maxPerUserPerDay = properties.push().maxPerUserPerDay();
    }

    public record RunResult(int sent, int skipped, int failed, int retried) {

        public boolean isEmpty() {
            return sent == 0 && skipped == 0 && failed == 0 && retried == 0;
        }
    }

    record Row(long id, long userId, Long tripId, NotificationType type, String payload, int attempts,
               Instant expiresAt) {
    }

    record Device(long id, String endpoint, String p256dh, String authSecret, int failureCount) {
    }

    @Scheduled(fixedDelayString = "${app.push.dispatch-interval-ms:3000}", initialDelay = 20_000)
    public void scheduledRun() {
        if (!schedulerEnabled || !keys.available()) {
            return;
        }
        try {
            RunResult result = runOnce();
            if (!result.isEmpty()) {
                log.info("Thông báo đẩy: gửi {} · bỏ qua {} · lỗi {} · thử lại {}", result.sent(), result.skipped(),
                        result.failed(), result.retried());
            }
        } catch (RuntimeException e) {
            log.error("Lượt gửi thông báo đẩy bị lỗi", e);
        }
    }

    public RunResult runOnce() {
        Instant now = clock.instant();
        releaseStuck(now);
        List<Row> rows = claim(now);
        int sent = 0;
        int skipped = 0;
        int failed = 0;
        int retried = 0;
        for (Row row : rows) {
            try {
                switch (process(row, now)) {
                    case SENT -> sent++;
                    case SKIPPED -> skipped++;
                    case FAILED -> failed++;
                    case RETRY -> retried++;
                }
            } catch (RuntimeException e) {   // 1 dòng lỗi không chặn các dòng khác
                log.error("Không gửi được thông báo đẩy {}: {}", row.id(), e.getMessage(), e);
                finish(row.id(), NotificationStatus.FAILED, truncate("ERROR: " + e.getMessage()));
                failed++;
            }
        }
        return new RunResult(sent, skipped, failed, retried);
    }

    // ---------------------------------------------------------------- claim

    private void releaseStuck(Instant now) {
        jdbc.update("""
                        UPDATE notifications SET status = 'PENDING', claimed_at = NULL, updated_at = ?
                        WHERE medium = 'PUSH' AND status = 'SENDING' AND claimed_at < ?
                        """,
                Db.utc(now), Db.utc(now.minus(STUCK_AFTER)));
    }

    private List<Row> claim(Instant now) {
        List<Row> rows = tx.execute(status -> {
            List<Row> due = jdbc.query("""
                            SELECT id, user_id, trip_id, type, payload, attempts, expires_at
                            FROM notifications
                            WHERE medium = 'PUSH' AND status = 'PENDING' AND send_after <= ?
                            ORDER BY send_after, id
                            LIMIT ?
                            FOR UPDATE SKIP LOCKED
                            """,
                    (rs, i) -> new Row(rs.getLong("id"), rs.getLong("user_id"),
                            (Long) rs.getObject("trip_id", Long.class), NotificationType.valueOf(rs.getString("type")),
                            rs.getString("payload"), rs.getInt("attempts"),
                            Db.instant(rs.getObject("expires_at", LocalDateTime.class))),
                    Db.utc(now), BATCH);
            if (!due.isEmpty()) {
                named.update("""
                                UPDATE notifications SET status = 'SENDING', claimed_at = :now, updated_at = :now
                                WHERE id IN (:ids)
                                """,
                        new MapSqlParameterSource("now", Db.utc(now))
                                .addValue("ids", due.stream().map(Row::id).toList()));
            }
            return due;
        });
        return rows == null ? List.of() : rows;
    }

    // ---------------------------------------------------------------- gửi 1 dòng

    private enum Outcome { SENT, SKIPPED, FAILED, RETRY }

    private Outcome process(Row row, Instant now) {
        if (row.expiresAt() != null && !now.isBefore(row.expiresAt())) {
            return skip(row, "EXPIRED");
        }
        UserNotificationPrefs prefs = preferences.of(row.userId());
        if (!prefs.allows(row.type().category(), NotificationMedium.PUSH)) {
            return skip(row, "CATEGORY_DISABLED");
        }
        if (row.type().respectsTripMute() && preferences.isTripMuted(row.tripId(), row.userId())) {
            return skip(row, "TRIP_MUTED");
        }
        boolean chat = row.type() == NotificationType.CHAT_MESSAGES;
        int cap = chat ? CHAT_MAX_PER_DAY : maxPerUserPerDay;
        if (sentToday(row.userId(), now, chat) >= cap) {
            log.warn("User {} đã nhận {} thông báo đẩy {}hôm nay, bỏ phần vượt", row.userId(), cap, chat ? "chat " : "");
            return skip(row, "DAILY_CAP");
        }
        List<Device> devices = jdbc.query("""
                        SELECT id, endpoint, p256dh, auth_secret, failure_count FROM push_subscriptions
                        WHERE user_id = ? ORDER BY last_seen_at DESC
                        """,
                (rs, i) -> new Device(rs.getLong("id"), rs.getString("endpoint"), rs.getString("p256dh"),
                        rs.getString("auth_secret"), rs.getInt("failure_count")),
                row.userId());
        if (devices.isEmpty()) {
            return skip(row, "NO_DEVICE");
        }

        PushContent content = PushPayloadBuilder.build(row.type(), row.tripId(), parse(row.payload()),
                prefs.isPushHideContent());
        byte[] payload = PushPayloadBuilder.json(objectMapper, row.userId(), content, now);
        boolean delivered = false;
        boolean retry = false;
        boolean rejected = false;
        Long retryAfter = null;
        for (Device device : devices) {
            Result result = sender.send(new Message(device.endpoint(), device.p256dh(), device.authSecret(), payload,
                    content.ttlSeconds(), content.urgency(), content.topic()));
            switch (result.outcome()) {
                case DELIVERED -> {
                    delivered = true;
                    jdbc.update("UPDATE push_subscriptions SET last_success_at = ?, failure_count = 0 WHERE id = ?",
                            Db.utc(now), device.id());
                }
                case GONE -> jdbc.update("DELETE FROM push_subscriptions WHERE id = ?", device.id());
                case RETRY -> {
                    retry = true;
                    if (result.retryAfterSeconds() != null) {
                        retryAfter = retryAfter == null ? result.retryAfterSeconds()
                                : Math.max(retryAfter, result.retryAfterSeconds());
                    }
                }
                case REJECTED -> {
                    rejected = true;
                    if (device.failureCount() + 1 >= MAX_REJECTIONS) {
                        jdbc.update("DELETE FROM push_subscriptions WHERE id = ?", device.id());
                    } else {
                        jdbc.update("UPDATE push_subscriptions SET failure_count = failure_count + 1 WHERE id = ?",
                                device.id());
                    }
                }
            }
        }

        if (delivered) {
            jdbc.update("""
                            UPDATE notifications SET status = 'SENT', sent_at = ?, updated_at = ?, last_error = NULL,
                                claimed_at = NULL
                            WHERE id = ?
                            """,
                    Db.utc(now), Db.utc(now), row.id());
            return Outcome.SENT;
        }
        if (retry) {
            return retryLater(row, now, retryAfter);
        }
        if (rejected) {
            finish(row.id(), NotificationStatus.FAILED, "REJECTED");
            return Outcome.FAILED;
        }
        return skip(row, "NO_DEVICE");   // mọi thiết bị đều đã gỡ (404/410)
    }

    private Outcome retryLater(Row row, Instant now, Long retryAfterSeconds) {
        int attempts = row.attempts() + 1;
        Optional<Instant> next = RetryPolicy.nextAttemptAt(attempts, now);
        if (next.isPresent() && retryAfterSeconds != null) {
            Instant hinted = now.plusSeconds(retryAfterSeconds);
            next = Optional.of(hinted.isAfter(next.get()) ? hinted : next.get());
        }
        if (next.isEmpty()) {
            finish(row.id(), NotificationStatus.FAILED, "RETRY_EXHAUSTED");
            return Outcome.FAILED;
        }
        if (row.expiresAt() != null && !next.get().isBefore(row.expiresAt())) {
            finish(row.id(), NotificationStatus.SKIPPED, "EXPIRED");
            return Outcome.SKIPPED;
        }
        jdbc.update("""
                        UPDATE notifications SET status = 'PENDING', attempts = ?, send_after = ?, last_error = ?,
                            claimed_at = NULL, updated_at = ?
                        WHERE id = ?
                        """,
                attempts, Db.utc(next.get()), "RETRY", Db.utc(now), row.id());
        return Outcome.RETRY;
    }

    /** Số push đã gửi cho người này từ 00:00 hôm nay (giờ VN); chat và các loại khác đếm riêng. */
    private int sentToday(long userId, Instant now, boolean chat) {
        Instant startOfDay = LocalDate.ofInstant(now, clock.getZone()).atStartOfDay(clock.getZone()).toInstant();
        Integer count = jdbc.queryForObject("""
                        SELECT COUNT(*) FROM notifications
                        WHERE user_id = ? AND medium = 'PUSH' AND status = 'SENT' AND sent_at >= ?
                          AND (type = 'CHAT_MESSAGES') = ?
                        """,
                Integer.class, userId, Db.utc(startOfDay), chat);
        return count == null ? 0 : count;
    }

    private Outcome skip(Row row, String reason) {
        finish(row.id(), NotificationStatus.SKIPPED, reason);
        return Outcome.SKIPPED;
    }

    private void finish(long id, NotificationStatus status, String reason) {
        Instant now = clock.instant();
        jdbc.update("""
                        UPDATE notifications SET status = ?, last_error = ?, claimed_at = NULL, updated_at = ?
                        WHERE id = ?
                        """,
                status.name(), reason, Db.utc(now), id);
    }

    private com.fasterxml.jackson.databind.JsonNode parse(String payload) {
        try {
            return objectMapper.readTree(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Payload thông báo không phải JSON hợp lệ", e);
        }
    }

    private static String truncate(String value) {
        return value == null ? null : value.length() <= 500 ? value : value.substring(0, 500);
    }
}
