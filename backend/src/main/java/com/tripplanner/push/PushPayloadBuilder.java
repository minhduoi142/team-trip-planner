package com.tripplanner.push;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripplanner.notification.NotificationCategory;
import com.tripplanner.notification.NotificationType;
import com.tripplanner.notification.mail.DigestItemFormatter;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Dòng outbox PUSH → nội dung thông báo trên điện thoại (docs/sdd-pwa-push.md §5.8). Bản tin hằng ngày đã có sẵn
 * {@code pushTitle/pushBody/pushTab} trong payload (do job dựng); sự kiện thành viên/chi tiêu dùng lại câu chữ của email
 * tóm tắt. Class thuần, có unit test.
 */
public final class PushPayloadBuilder {

    static final int MAX_TITLE = 60;
    static final int MAX_BODY = 140;

    private PushPayloadBuilder() {
    }

    /** Nội dung + tham số gửi. {@code url} luôn là đường dẫn tương đối trong app. */
    public record PushContent(String title, String body, String url, String tag, String topic, int ttlSeconds,
                              String urgency) {
    }

    public static PushContent build(NotificationType type, Long tripId, JsonNode p) {
        return build(type, tripId, p, false);
    }

    /** @param hideContent người nhận chọn "ẩn nội dung tin nhắn": tin chat chỉ hiện số tin, không hiện ai nói gì */
    public static PushContent build(NotificationType type, Long tripId, JsonNode p, boolean hideContent) {
        String tripTitle = text(p, "tripTitle", "Chuyến đi");
        if (type == NotificationType.CHAT_MESSAGES) {
            return chat(tripId, tripTitle, p, hideContent);
        }
        if (type.isDaily()) {
            String tab = text(p, "pushTab", type == NotificationType.COUNTDOWN ? "itinerary" : "availability");
            return new PushContent(
                    clip(text(p, "pushTitle", tripTitle), MAX_TITLE),
                    clip(text(p, "pushBody", ""), MAX_BODY),
                    tripId == null ? "/trips" : "/trips/" + tripId + "?tab=" + tab,
                    tripId == null ? "daily" : "daily-" + tripId,
                    tripId == null ? null : "d" + tripId,
                    (int) Duration.ofHours(type == NotificationType.DATE_REMINDER_FINAL ? 24 : 12).toSeconds(),
                    "normal");
        }
        String body = DigestItemFormatter.singleSubject(type, p);
        String url;
        if (type == NotificationType.YOU_WERE_REMOVED || tripId == null) {
            url = "/trips";
        } else {
            url = "/trips/" + tripId + "?tab="
                    + (type.category() == NotificationCategory.EXPENSE ? "expenses" : "overview");
        }
        String tag = (type.category() == NotificationCategory.EXPENSE ? "exp-" : "mem-") + (tripId == null ? 0 : tripId);
        return new PushContent(clip(tripTitle, MAX_TITLE), clip(body, MAX_BODY), url, tag, null,
                (int) Duration.ofHours(24).toSeconds(), "normal");
    }

    /** "Mai: ok 22h nhé" / "Mai: [2 ảnh]" / "… · và 3 tin khác"; ẩn nội dung → "3 tin nhắn mới". */
    static PushContent chat(Long tripId, String tripTitle, JsonNode p, boolean hideContent) {
        int count = Math.max(1, p.path("count").asInt(1));
        String body;
        if (hideContent) {
            body = count == 1 ? "Có tin nhắn mới" : count + " tin nhắn mới";
        } else {
            int images = p.path("imageCount").asInt(0);
            String preview = text(p, "preview", "");
            String what = preview.isEmpty() ? (images > 0 ? "[" + images + " ảnh]" : "đã gửi một tin")
                    : (images > 0 ? "[" + images + " ảnh] " + preview : preview);
            String more = count > 1 ? " · và " + (count - 1) + " tin khác" : "";
            String head = text(p, "senderName", "Ai đó") + ": ";
            // Cắt phần nội dung trước để luôn giữ được "và N tin khác"
            body = head + clip(what, Math.max(10, MAX_BODY - head.length() - more.length())) + more;
        }
        return new PushContent("💬 " + clip(tripTitle, MAX_TITLE - 2), clip(body, MAX_BODY),
                tripId == null ? "/trips" : "/trips/" + tripId + "?tab=chat",
                "chat-" + (tripId == null ? 0 : tripId),
                tripId == null ? null : "c" + tripId,
                (int) Duration.ofHours(1).toSeconds(), "normal");
    }

    /** JSON giải mã trong service worker. {@code uid} để SW kiểm máy đang đăng nhập đúng người (§6.3). */
    public static byte[] json(ObjectMapper mapper, long userId, PushContent content, Instant now) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("v", 1);
        json.put("uid", userId);
        json.put("tag", content.tag());
        json.put("title", content.title());
        json.put("body", content.body());
        json.put("url", content.url());
        json.put("ts", now.toEpochMilli());
        try {
            byte[] bytes = mapper.writeValueAsString(json).getBytes(StandardCharsets.UTF_8);
            if (bytes.length > WebPushEncryption.MAX_PLAINTEXT) {
                throw new IllegalArgumentException("Nội dung push quá dài");
            }
            return bytes;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Không dựng được JSON push", e);
        }
    }

    /** Cắt theo code point (không cắt đôi emoji), thêm "…". */
    static String clip(String value, int max) {
        if (value == null) {
            return "";
        }
        String trimmed = value.strip();
        if (trimmed.codePointCount(0, trimmed.length()) <= max) {
            return trimmed;
        }
        int end = trimmed.offsetByCodePoints(0, max - 1);
        return trimmed.substring(0, end).stripTrailing() + "…";
    }

    private static String text(JsonNode p, String field, String fallback) {
        JsonNode value = p.get(field);
        return value == null || value.isNull() || value.asText().isBlank() ? fallback : value.asText();
    }
}
