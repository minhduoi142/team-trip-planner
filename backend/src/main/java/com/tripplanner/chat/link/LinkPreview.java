package com.tripplanner.chat.link;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Cache xem trước link dùng chung (docs/sdd-trip-chat.md 5.2). Khóa = SHA-256 của URL đã chuẩn hóa. Dòng được tạo /
 * giành quyền tải bằng câu SQL nguyên tử trong {@link LinkPreviewRepository}, entity này chỉ để đọc và ghi kết quả.
 */
@Entity
@Table(name = "link_previews")
@Getter
@Setter
@NoArgsConstructor
public class LinkPreview {

    public static final String PENDING = "PENDING";
    public static final String OK = "OK";
    public static final String EMPTY = "EMPTY";
    public static final String FAILED = "FAILED";

    @Id
    @Column(name = "url_hash", length = 64, columnDefinition = "CHAR(64)")
    private String urlHash;

    @Column(name = "url", length = 2000, nullable = false)
    private String url;

    @Column(name = "status", length = 10, nullable = false)
    private String status;

    @Column(name = "site_name", length = 100)
    private String siteName;

    @Column(name = "title", length = 300)
    private String title;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "image_key", length = 200)
    private String imageKey;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Column(name = "fetched_at", nullable = false)
    private Instant fetchedAt;
}
