package com.tripplanner.notification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Dòng outbox: 1 sự kiện cho 1 người nhận. Ghi bằng {@link NotificationOutbox} (JDBC), gửi bằng
 * {@link NotificationDispatcher}. {@code userId}/{@code tripId} để dạng id (không @ManyToOne): outbox chỉ chuyển
 * dữ liệu, mọi thứ cần hiển thị đã chụp sẵn trong {@code payload}.
 */
@Entity
@Table(name = "notifications")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "trip_id")
    private Long tripId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "type", nullable = false, length = 30)
    private NotificationType type;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "medium", nullable = false, length = 8)
    private NotificationMedium medium;

    @Column(name = "payload", nullable = false, columnDefinition = "JSON")
    private String payload;

    @Column(name = "dedup_key", length = 150, unique = true)
    private String dedupKey;

    @Column(name = "coalesce_key", length = 100)
    private String coalesceKey;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 12)
    private NotificationStatus status;

    @Column(name = "send_after", nullable = false)
    private Instant sendAfter;

    /** Dòng hằng ngày (bản tin sáng): quá hạn này chưa gửi được thì bỏ (SKIPPED), không gửi tin cũ. */
    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "attempts", nullable = false, columnDefinition = "TINYINT")
    private Integer attempts;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
