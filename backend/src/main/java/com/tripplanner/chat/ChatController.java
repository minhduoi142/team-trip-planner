package com.tripplanner.chat;

import com.tripplanner.auth.CurrentUser;
import com.tripplanner.chat.dto.ChatDtos.ChatImageUploadResponse;
import com.tripplanner.chat.dto.ChatDtos.EditMessageRequest;
import com.tripplanner.chat.dto.ChatDtos.MarkChatReadRequest;
import com.tripplanner.chat.dto.ChatDtos.MessagePageResponse;
import com.tripplanner.chat.dto.ChatDtos.MessageResponse;
import com.tripplanner.chat.dto.ChatDtos.SendMessageRequest;
import com.tripplanner.chat.dto.ChatDtos.UnreadCountResponse;
import com.tripplanner.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import java.util.concurrent.TimeUnit;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Chat nhóm (docs/sdd-trip-chat.md 3.2). Gửi / sửa / xóa qua REST; sự kiện tức thời phát qua WebSocket
 * {@code /topic/trips/{tripId}/chat} sau khi commit.
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@Tag(name = "Chat", description = "Chat nhóm trong chuyến: REST để gửi, WebSocket STOMP /ws/chat để nhận")
@SecurityRequirement(name = OpenApiConfig.BEARER)
public class ChatController {

    private final ChatService chatService;
    private final ChatImageService imageService;

    @GetMapping("/trips/{tripId}/messages")
    @Operation(summary = "Lịch sử chat: ?before=id (trang cũ hơn, mặc định mới nhất) hoặc ?after=id (bù tin mới)")
    public MessagePageResponse list(@AuthenticationPrincipal Jwt jwt, @PathVariable Long tripId,
                                    @RequestParam(required = false) Long before,
                                    @RequestParam(required = false) Long after,
                                    @RequestParam(required = false) Integer limit) {
        Long userId = CurrentUser.id(jwt);
        return after != null
                ? chatService.pageAfter(tripId, userId, after)
                : chatService.pageBefore(tripId, userId, before, limit);
    }

    @PostMapping("/trips/{tripId}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Gửi tin (mọi thành viên); tối đa 10 tin / 10 giây")
    public MessageResponse send(@AuthenticationPrincipal Jwt jwt, @PathVariable Long tripId,
                                @Valid @RequestBody SendMessageRequest request) {
        return chatService.send(tripId, CurrentUser.id(jwt), request);
    }

    @PutMapping("/messages/{messageId}")
    @Operation(summary = "Sửa tin của mình (trong 15 phút)")
    public MessageResponse edit(@AuthenticationPrincipal Jwt jwt, @PathVariable Long messageId,
                                @Valid @RequestBody EditMessageRequest request) {
        return chatService.edit(messageId, CurrentUser.id(jwt), request);
    }

    @DeleteMapping("/messages/{messageId}")
    @Operation(summary = "Xóa tin (người gửi / OWNER); nội dung bị xóa hẳn")
    public MessageResponse delete(@AuthenticationPrincipal Jwt jwt, @PathVariable Long messageId) {
        return chatService.delete(messageId, CurrentUser.id(jwt));
    }

    @PutMapping("/trips/{tripId}/messages/read")
    @Operation(summary = "Đánh dấu đã đọc tới tin này (chỉ tăng)")
    public UnreadCountResponse markRead(@AuthenticationPrincipal Jwt jwt, @PathVariable Long tripId,
                                        @Valid @RequestBody MarkChatReadRequest request) {
        return chatService.markRead(tripId, CurrentUser.id(jwt), request.lastReadId());
    }

    @GetMapping("/trips/{tripId}/messages/unread")
    @Operation(summary = "Số tin chưa đọc")
    public UnreadCountResponse unread(@AuthenticationPrincipal Jwt jwt, @PathVariable Long tripId) {
        return chatService.unread(tripId, CurrentUser.id(jwt));
    }

    @PostMapping(value = "/trips/{tripId}/chat-images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Tải 1 ảnh chat (JPG/PNG/WebP ≤ 10 MB) vào kho riêng tư; gửi imageKey kèm tin trong 24 giờ")
    public ChatImageUploadResponse uploadImage(@AuthenticationPrincipal Jwt jwt, @PathVariable Long tripId,
                                               @RequestPart("file") MultipartFile file) {
        return imageService.upload(tripId, CurrentUser.id(jwt), file);
    }

    @GetMapping("/messages/{messageId}/images/{index}")
    @Operation(summary = "Tải ảnh của tin (chỉ thành viên chuyến); không có URL công khai")
    public ResponseEntity<byte[]> image(@AuthenticationPrincipal Jwt jwt, @PathVariable Long messageId,
                                        @PathVariable int index) {
        ChatImageService.ImageFile file = imageService.read(messageId, index, CurrentUser.id(jwt));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.contentType()))
                .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Disposition", "inline")
                .body(file.content());
    }
}
