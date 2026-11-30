package com.tripplanner.chat;

import com.tripplanner.user.User;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.BatchSize;

/** Một tin nhắn trong phòng chat của chuyến (docs/sdd-trip-chat.md). Xóa mềm: body = null, deletedAt có giá trị. */
@Entity
@Table(name = "trip_messages")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TripMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "trip_id", nullable = false, updatable = false)
    private Long tripId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sender_id", updatable = false)
    private User sender;

    @Column(name = "body", length = 2000)
    private String body;

    /** Khóa của thẻ xem trước link (link_previews.url_hash), đợt C2. */
    @Column(name = "link_url_hash", length = 64, columnDefinition = "CHAR(64)")
    private String linkUrlHash;

    /** 0..4 ảnh (đợt C2). */
    @ElementCollection
    @CollectionTable(name = "trip_message_images", joinColumns = @JoinColumn(name = "message_id"))
    @OrderColumn(name = "position", columnDefinition = "TINYINT")
    @BatchSize(size = 100)
    @Builder.Default
    private List<ChatImage> images = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "edited_at")
    private Instant editedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public boolean isSentBy(Long userId) {
        return sender != null && sender.getId().equals(userId);
    }
}
