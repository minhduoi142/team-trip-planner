package com.tripplanner.chat.summary.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;

/** DTO của tóm tắt chat bằng AI (docs/sdd-chat-summary.md 5.8–5.9). FE copy 1:1 vào types/chatSummary.ts. */
public final class ChatSummaryDtos {

    private ChatSummaryDtos() {
    }

    /** UNREAD: các tin sau mốc đã đọc của người bấm. LAST_24H: các tin trong 24 giờ qua. */
    public enum ChatSummaryScope { UNREAD, LAST_24H }

    public record ChatSummaryRequest(@NotNull ChatSummaryScope scope) {
    }

    /**
     * Một dòng tóm tắt. {@code person}: người hỏi (openQuestions) / người làm (actionItems), có thể null.
     * {@code refs}: id tin nhắn làm nguồn (0–3), luôn nằm trong đoạn đã tóm tắt.
     */
    public record SummaryItemResponse(String text, String person, List<Long> refs) {
    }

    @Schema(description = "Bản tóm tắt; chỉ người bấm thấy, không lưu DB (cache 60 phút)")
    public record ChatSummaryResponse(
            String overview,
            List<SummaryItemResponse> decisions,
            List<SummaryItemResponse> openQuestions,
            List<SummaryItemResponse> actionItems,
            List<SummaryItemResponse> highlights,
            ChatSummaryScope scope,
            long fromMessageId,
            long toMessageId,
            int messageCount,
            /** Đoạn quá dài: chỉ tóm phần gần nhất */
            boolean truncated,
            /** Lấy từ cache (đã có người tóm cùng đoạn này) */
            boolean cached,
            Instant generatedAt,
            String providerLabel) {

        public ChatSummaryResponse withMeta(ChatSummaryScope newScope, boolean isCached) {
            return new ChatSummaryResponse(overview, decisions, openQuestions, actionItems, highlights, newScope,
                    fromMessageId, toMessageId, messageCount, truncated, isCached, generatedAt, providerLabel);
        }
    }

    /**
     * {@code available}: máy chủ có AI (bật + có ít nhất 1 key). {@code enabled}: chuyến này đã được OWNER bật.
     * {@code providers}: nhà cung cấp theo thứ tự thử, để hiện trong lời báo cho thành viên.
     */
    public record ChatAiSettingsResponse(boolean available, boolean enabled, List<String> providers) {
    }

    public record UpdateChatAiRequest(@NotNull Boolean enabled) {
    }
}
