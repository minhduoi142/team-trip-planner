package com.tripplanner.chat;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TripMessageRepository extends JpaRepository<TripMessage, Long> {

    /** Trang tin cũ hơn {@code beforeId} (id giảm dần; service đảo lại thành tăng dần). */
    @Query("""
            select m from TripMessage m left join fetch m.sender
            where m.tripId = :tripId and m.id < :beforeId
            order by m.id desc
            """)
    List<TripMessage> findPageBefore(@Param("tripId") Long tripId, @Param("beforeId") Long beforeId,
                                     Pageable page);

    /** Tin mới hơn {@code afterId} (id tăng dần): bù tin khi kết nối lại / hỏi định kỳ. */
    @Query("""
            select m from TripMessage m left join fetch m.sender
            where m.tripId = :tripId and m.id > :afterId
            order by m.id asc
            """)
    List<TripMessage> findPageAfter(@Param("tripId") Long tripId, @Param("afterId") Long afterId, Pageable page);

    @Query("""
            select count(m) from TripMessage m
            where m.tripId = :tripId and m.id > :lastReadId and m.deletedAt is null
              and (m.sender is null or m.sender.id <> :userId)
            """)
    long countUnread(@Param("tripId") Long tripId, @Param("userId") Long userId,
                     @Param("lastReadId") long lastReadId);

    /** Tóm tắt chat (docs/sdd-chat-summary.md): tin chưa xóa sau {@code afterId}, mới nhất trước. */
    @Query("""
            select m from TripMessage m left join fetch m.sender
            where m.tripId = :tripId and m.id > :afterId and m.deletedAt is null
            order by m.id desc
            """)
    List<TripMessage> findLiveAfterDesc(@Param("tripId") Long tripId, @Param("afterId") long afterId, Pageable page);

    /** Tóm tắt chat: tin chưa xóa gửi từ {@code since}, mới nhất trước. */
    @Query("""
            select m from TripMessage m left join fetch m.sender
            where m.tripId = :tripId and m.createdAt >= :since and m.deletedAt is null
            order by m.id desc
            """)
    List<TripMessage> findLiveSinceDesc(@Param("tripId") Long tripId, @Param("since") Instant since, Pageable page);

    /** Tóm tắt chat: ngữ cảnh = tin chưa xóa ngay trước {@code beforeId}, mới nhất trước. */
    @Query("""
            select m from TripMessage m left join fetch m.sender
            where m.tripId = :tripId and m.id < :beforeId and m.deletedAt is null
            order by m.id desc
            """)
    List<TripMessage> findLiveBeforeDesc(@Param("tripId") Long tripId, @Param("beforeId") long beforeId,
                                         Pageable page);

    @Query("select coalesce(max(m.id), 0) from TripMessage m where m.tripId = :tripId")
    long findLatestId(@Param("tripId") Long tripId);

    /** Mốc đã đọc của 1 người (0 nếu chưa có dòng). Native vì bảng trip_chat_reads không có entity. */
    @Query(value = "SELECT COALESCE(MAX(last_read_id), 0) FROM trip_chat_reads WHERE trip_id = :tripId AND user_id = :userId",
            nativeQuery = true)
    long findLastReadId(@Param("tripId") Long tripId, @Param("userId") Long userId);

    /** Chỉ tăng, không lùi (GREATEST). Người gọi đã được kiểm là thành viên (FK tới trip_members). */
    @Modifying
    @Query(value = """
            INSERT INTO trip_chat_reads (trip_id, user_id, last_read_id) VALUES (:tripId, :userId, :lastReadId)
            ON DUPLICATE KEY UPDATE last_read_id = GREATEST(last_read_id, VALUES(last_read_id))
            """, nativeQuery = true)
    void markRead(@Param("tripId") Long tripId, @Param("userId") Long userId, @Param("lastReadId") long lastReadId);

    // ---------------------------------------------------------------- đợt C2

    /** Các key ảnh đã gắn vào tin nào đó (để chặn gắn lại / để dọn ảnh mồ côi). */
    @Query(value = "SELECT file_key FROM trip_message_images WHERE file_key IN (:keys)", nativeQuery = true)
    List<String> findUsedImageKeys(@Param("keys") Collection<String> keys);

    @Query(value = """
            SELECT i.file_key FROM trip_message_images i JOIN trip_messages m ON m.id = i.message_id
            WHERE m.trip_id = :tripId
            """, nativeQuery = true)
    List<String> findImageKeysByTripId(@Param("tripId") Long tripId);

    /** Các tin gần đây (chưa xóa) dùng link này: phát PREVIEW khi tải xong. */
    @Query("""
            select m from TripMessage m left join fetch m.sender
            where m.linkUrlHash = :hash and m.deletedAt is null and m.createdAt > :since
            order by m.id desc
            """)
    List<TripMessage> findRecentByLinkHash(@Param("hash") String hash, @Param("since") Instant since,
                                           Pageable page);
}
