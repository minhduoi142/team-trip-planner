package com.tripplanner.chat.link;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LinkPreviewRepository extends JpaRepository<LinkPreview, String> {

    /** Tạo dòng nếu chưa có (status FAILED, fetched_at rất cũ = "hết hạn", để claim ngay sau đó giành được). */
    @Modifying
    @Query(value = """
            INSERT IGNORE INTO link_previews (url_hash, url, status, fetched_at)
            VALUES (:hash, :url, 'FAILED', '1970-01-02 00:00:00')
            """, nativeQuery = true)
    int insertIfAbsent(@Param("hash") String hash, @Param("url") String url);

    /** 1 nếu dòng đã hết hạn theo trạng thái (cùng điều kiện với claim). Native để không nạp entity cũ vào context. */
    @Query(value = """
            SELECT COUNT(*) FROM link_previews
            WHERE url_hash = :hash AND (
                  (status = 'OK' AND fetched_at < :okBefore)
               OR (status IN ('EMPTY', 'FAILED') AND fetched_at < :failBefore)
               OR (status = 'PENDING' AND fetched_at < :pendingBefore))
            """, nativeQuery = true)
    long countExpired(@Param("hash") String hash, @Param("okBefore") Instant okBefore,
                      @Param("failBefore") Instant failBefore,
                      @Param("pendingBefore") Instant pendingBefore);

    /**
     * Giành quyền tải lại (nguyên tử): chỉ chuyển sang PENDING khi dòng đã hết hạn theo trạng thái. Trả 1 = mình
     * giành được (phải tải), 0 = còn hạn hoặc người khác đang tải. Thời điểm truyền vào là UTC.
     */
    @Modifying
    @Query(value = """
            UPDATE link_previews SET status = 'PENDING', fetched_at = :now
            WHERE url_hash = :hash AND (
                  (status = 'OK' AND fetched_at < :okBefore)
               OR (status IN ('EMPTY', 'FAILED') AND fetched_at < :failBefore)
               OR (status = 'PENDING' AND fetched_at < :pendingBefore))
            """, nativeQuery = true)
    int claim(@Param("hash") String hash, @Param("now") Instant now,
              @Param("okBefore") Instant okBefore, @Param("failBefore") Instant failBefore,
              @Param("pendingBefore") Instant pendingBefore);
}
