package com.tripplanner.push.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;

/** DTO thông báo đẩy (docs/sdd-pwa-push.md §5.3). FE copy 1:1 vào types/push.ts. */
public final class PushDtos {

    private PushDtos() {
    }

    /** @param enabled máy chủ có cặp khoá VAPID hợp lệ và đang bật */
    public record PushConfigResponse(boolean enabled, String vapidPublicKey) {
    }

    /** Đúng hình dạng {@code PushSubscription.toJSON()} của trình duyệt (bỏ qua expirationTime). */
    public record PushSubscriptionRequest(
            @NotBlank @Size(max = 1024) String endpoint,
            @NotNull @Valid PushKeys keys) {
    }

    public record PushKeys(
            @NotBlank @Size(max = 100) String p256dh,
            @NotBlank @Size(max = 32) String auth) {
    }

    public record PushDeviceResponse(
            Long id,
            String deviceLabel,
            Instant createdAt,
            Instant lastSeenAt,
            Instant lastSuccessAt) {
    }

    /** @param delivered số thiết bị dịch vụ đẩy đã nhận; {@code devices} tổng số thiết bị đã thử */
    public record PushTestResponse(int delivered, int devices) {
    }
}
