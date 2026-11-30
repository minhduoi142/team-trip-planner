package com.tripplanner.chat.summary;

import com.tripplanner.auth.CurrentUser;
import com.tripplanner.chat.summary.dto.ChatSummaryDtos.ChatAiSettingsResponse;
import com.tripplanner.chat.summary.dto.ChatSummaryDtos.ChatSummaryRequest;
import com.tripplanner.chat.summary.dto.ChatSummaryDtos.ChatSummaryResponse;
import com.tripplanner.chat.summary.dto.ChatSummaryDtos.UpdateChatAiRequest;
import com.tripplanner.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Tóm tắt chat bằng AI (docs/sdd-chat-summary.md 5.8–5.9). */
@RestController
@RequestMapping("/api/v1/trips/{tripId}")
@RequiredArgsConstructor
@Tag(name = "Chat AI", description = "Tóm tắt chat nhóm bằng AI miễn phí (Groq / Cloudflare Workers AI)")
@SecurityRequirement(name = OpenApiConfig.BEARER)
public class ChatSummaryController {

    private final ChatSummaryService service;

    @GetMapping("/chat-ai")
    @Operation(summary = "Máy chủ có AI không, chuyến này đã bật tóm tắt AI chưa (mọi thành viên)")
    public ChatAiSettingsResponse settings(@AuthenticationPrincipal Jwt jwt, @PathVariable Long tripId) {
        return service.settings(tripId, CurrentUser.id(jwt));
    }

    @PutMapping("/chat-ai")
    @Operation(summary = "Bật/tắt tóm tắt chat bằng AI cho chuyến (chỉ OWNER)")
    public ChatAiSettingsResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable Long tripId,
                                         @Valid @RequestBody UpdateChatAiRequest request) {
        return service.update(tripId, CurrentUser.id(jwt), request.enabled());
    }

    @PostMapping("/chat/summary")
    @Operation(summary = "Tóm tắt tin chưa đọc hoặc 24 giờ qua (mọi thành viên, khi chuyến đã bật)",
            description = "Nội dung chữ của các tin (đã ẩn số điện thoại/email/dãy số dài; không gửi ảnh, URL đầy đủ) "
                    + "được gửi tới nhà cung cấp AI bên ngoài. Kết quả không lưu DB, cache 60 phút cho cả chuyến.")
    public ChatSummaryResponse summarize(@AuthenticationPrincipal Jwt jwt, @PathVariable Long tripId,
                                         @Valid @RequestBody ChatSummaryRequest request) {
        return service.summarize(tripId, CurrentUser.id(jwt), request.scope());
    }
}
