package com.tripplanner.chat.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** DTO (record) của package chat (docs/sdd-trip-chat.md mục 3.3), gom 1 file. FE copy 1:1 sang types/chat.ts. */
public final class ChatDtos {

    private ChatDtos() {
    }

    /**
     * {@code body} được trim; bắt buộc có chữ nếu không kèm ảnh. {@code clientId}: UUID do client sinh, không lưu DB,
     * chỉ trả lại để FE thay bong bóng "đang gửi" bằng tin thật. {@code imageKeys}: 0..4 key từ POST /chat-images.
     */
    public record SendMessageRequest(
            @Size(max = 2000, message = "Tin nhắn tối đa 2000 ký tự") String body,
            @Size(max = 36, message = "clientId tối đa 36 ký tự") String clientId,
            @Size(max = 4, message = "Tối đa 4 ảnh") List<@NotBlank @Size(max = 200) String> imageKeys) {
    }

    public record EditMessageRequest(
            @NotBlank(message = "Tin nhắn không được để trống")
            @Size(max = 2000, message = "Tin nhắn tối đa 2000 ký tự") String body) {
    }

    public record MarkChatReadRequest(@NotNull @Positive Long lastReadId) {
    }

    /** Ảnh đính kèm (đợt C2). */
    public record ChatImageResponse(int index, Integer width, Integer height) {
    }

    /** Thẻ xem trước link (đợt C2). status: PENDING | OK | EMPTY | FAILED. */
    public record LinkPreviewResponse(String url, String status, String siteName, String title, String description,
                                      String imageUrl) {
    }

    /**
     * {@code senderLeft}: người gửi không còn trong nhóm (hoặc đã xóa tài khoản). {@code mine}/{@code canEdit}/
     * {@code canDelete} luôn false trong sự kiện WebSocket (một sự kiện cho cả phòng): FE tự tính.
     */
    public record MessageResponse(
            Long id,
            Long senderId,
            String senderName,
            String senderAvatarUrl,
            boolean senderLeft,
            String body,
            Instant createdAt,
            Instant editedAt,
            boolean deleted,
            boolean mine,
            boolean canEdit,
            boolean canDelete,
            String clientId,
            List<ChatImageResponse> images,
            LinkPreviewResponse link) {
    }

    /** {@code messages}: id tăng dần. {@code hasMore}: còn tin cũ hơn (chỉ có nghĩa với trang "before"). */
    public record MessagePageResponse(List<MessageResponse> messages, boolean hasMore, long lastReadId,
                                      long unreadCount) {
    }

    public record UnreadCountResponse(long unreadCount) {
    }

    /** Kết quả tải ảnh chat (đợt C2): gửi {@code imageKey} trong SendMessageRequest.imageKeys. */
    public record ChatImageUploadResponse(String imageKey, Integer width, Integer height) {
    }

    /** Sự kiện gửi qua /topic/trips/{tripId}/chat. type: NEW | EDITED | DELETED | PREVIEW | TYPING. */
    public record ChatEvent(String type, MessageResponse message, Long userId, String userName) {
    }
}
