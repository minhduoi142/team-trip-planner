package com.tripplanner.push;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripplanner.notification.NotificationType;
import com.tripplanner.push.PushPayloadBuilder.PushContent;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PushPayloadBuilderTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void dailyRowsUseTheTextPreparedByTheJob() {
        JsonNode p = mapper.valueToTree(Map.of("tripTitle", "Đà Lạt", "pushTitle", "⏳ Còn 9 ngày · Đà Lạt",
                "pushBody", "Bạn còn 2 việc: Đặt xe, Mua sim", "pushTab", "checklist"));
        PushContent content = PushPayloadBuilder.build(NotificationType.COUNTDOWN, 12L, p);
        assertThat(content.title()).isEqualTo("⏳ Còn 9 ngày · Đà Lạt");
        assertThat(content.url()).isEqualTo("/trips/12?tab=checklist");
        assertThat(content.tag()).isEqualTo("daily-12");
        assertThat(content.topic()).isEqualTo("d12");
        assertThat(content.ttlSeconds()).isEqualTo(12 * 3600);
    }

    @Test
    void eventsReuseDigestWording() {
        JsonNode p = mapper.valueToTree(Map.of("tripTitle", "Đà Lạt", "memberName", "Ngọc"));
        PushContent joined = PushPayloadBuilder.build(NotificationType.MEMBER_JOINED, 12L, p);
        assertThat(joined.title()).isEqualTo("Đà Lạt");
        assertThat(joined.body()).contains("Ngọc");
        assertThat(joined.url()).isEqualTo("/trips/12?tab=overview");
        assertThat(PushPayloadBuilder.build(NotificationType.YOU_WERE_REMOVED, 12L, p).url()).isEqualTo("/trips");
    }

    @Test
    void clipsByCodePointWithoutBreakingEmoji() {
        String text = "🎒".repeat(70);
        String clipped = PushPayloadBuilder.clip(text, 60);
        assertThat(clipped.codePointCount(0, clipped.length())).isEqualTo(60);
        assertThat(clipped).endsWith("🎒…");
        assertThat(PushPayloadBuilder.clip("  ngắn  ", 60)).isEqualTo("ngắn");
    }

    @Test
    void jsonCarriesUserIdForTheServiceWorkerCheck() throws Exception {
        byte[] json = PushPayloadBuilder.json(mapper, 42, new PushContent("T", "B", "/trips", "tag", null, 60,
                "normal"), Instant.ofEpochMilli(1000));
        JsonNode node = mapper.readTree(new String(json, StandardCharsets.UTF_8));
        assertThat(node.get("v").asInt()).isEqualTo(1);
        assertThat(node.get("uid").asLong()).isEqualTo(42);
        assertThat(node.get("url").asText()).isEqualTo("/trips");
        assertThat(node.get("ts").asLong()).isEqualTo(1000);
    }
    @Test
    void chatMessagesShowSenderPreviewAndHowManyMore() {
        JsonNode one = mapper.valueToTree(Map.of("tripTitle", "Đà Lạt", "senderName", "Mai", "preview", "ok 22h nhé",
                "imageCount", 0, "count", 1));
        PushContent content = PushPayloadBuilder.build(NotificationType.CHAT_MESSAGES, 12L, one);
        assertThat(content.title()).isEqualTo("💬 Đà Lạt");
        assertThat(content.body()).isEqualTo("Mai: ok 22h nhé");
        assertThat(content.url()).isEqualTo("/trips/12?tab=chat");
        assertThat(content.tag()).isEqualTo("chat-12");
        assertThat(content.topic()).isEqualTo("c12");
        assertThat(content.ttlSeconds()).isEqualTo(3600);

        JsonNode many = mapper.valueToTree(Map.of("tripTitle", "Đà Lạt", "senderName", "Mai",
                "preview", "x".repeat(300), "imageCount", 0, "count", 4));
        String body = PushPayloadBuilder.build(NotificationType.CHAT_MESSAGES, 12L, many).body();
        assertThat(body).startsWith("Mai: xxx").endsWith("… · và 3 tin khác");
        assertThat(body.codePointCount(0, body.length())).isLessThanOrEqualTo(PushPayloadBuilder.MAX_BODY);

        java.util.Map<String, Object> images = new java.util.HashMap<>(Map.of("tripTitle", "Đà Lạt",
                "senderName", "Mai", "imageCount", 2, "count", 1));
        images.put("preview", null);
        assertThat(PushPayloadBuilder.build(NotificationType.CHAT_MESSAGES, 12L, mapper.valueToTree(images)).body())
                .isEqualTo("Mai: [2 ảnh]");
    }

    @Test
    void hiddenChatContentShowsOnlyTheCount() {
        JsonNode p = mapper.valueToTree(Map.of("tripTitle", "Đà Lạt", "senderName", "Mai", "preview", "bí mật",
                "imageCount", 0, "count", 3));
        PushContent content = PushPayloadBuilder.build(NotificationType.CHAT_MESSAGES, 12L, p, true);
        assertThat(content.body()).isEqualTo("3 tin nhắn mới");
        assertThat(content.body()).doesNotContain("Mai").doesNotContain("bí mật");
        // Chỉ áp dụng cho chat
        JsonNode joined = mapper.valueToTree(Map.of("tripTitle", "Đà Lạt", "memberName", "Ngọc"));
        assertThat(PushPayloadBuilder.build(NotificationType.MEMBER_JOINED, 12L, joined, true).body()).contains("Ngọc");
    }
}
