package com.tripplanner.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.tripplanner.support.IntegrationTest;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Chat qua REST (docs/sdd-trip-chat.md). linh OWNER, mai EDITOR, ngọc VIEWER. */
class ChatIntegrationTest extends IntegrationTest {

    private String linhToken;
    private String maiToken;
    private String ngocToken;
    private long tripId;
    private long linh;
    private long mai;
    private long ngoc;

    @BeforeEach
    void setUp() throws Exception {
        linhToken = register("linh", "Linh");
        maiToken = register("mai", "Mai");
        ngocToken = register("ngoc", "Ngọc");
        linh = userId(linhToken);
        mai = userId(maiToken);
        ngoc = userId(ngocToken);
        JsonNode trip = send(post("/api/v1/trips"), linhToken, Map.of("title", "Phú Quốc"), 201);
        tripId = trip.get("id").asLong();
        String code = trip.get("inviteCode").asText();
        send(post("/api/v1/trips/join/" + code), maiToken, null, 200);
        send(post("/api/v1/trips/join/" + code), ngocToken, null, 200);
        send(patch("/api/v1/trips/" + tripId + "/members/" + ngoc), linhToken, Map.of("role", "VIEWER"), 200);
    }

    private JsonNode send(MockHttpServletRequestBuilder request, String token, Object body, int expected)
            throws Exception {
        MockHttpServletRequestBuilder r = auth(request, token);
        if (body != null) {
            r = r.contentType(MediaType.APPLICATION_JSON).content(json(body));
        }
        String content = mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return content.isEmpty() ? null : read(content);
    }

    private JsonNode say(String token, String body) throws Exception {
        Map<String, Object> req = new HashMap<>();
        req.put("body", body);
        req.put("clientId", "c-" + body.hashCode());
        return send(post("/api/v1/trips/" + tripId + "/messages"), token, req, 201);
    }

    private JsonNode page(String token, String query) throws Exception {
        return send(get("/api/v1/trips/" + tripId + "/messages" + query), token, null, 200);
    }

    @Test
    void sendAndPageByIdWithCursors() throws Exception {
        JsonNode first = say(ngocToken, "  Chào cả nhà  ");   // VIEWER gửi được, body được trim
        assertThat(first.get("body").asText()).isEqualTo("Chào cả nhà");
        assertThat(first.get("mine").asBoolean()).isTrue();
        assertThat(first.get("canEdit").asBoolean()).isTrue();
        assertThat(first.get("clientId").asText()).isEqualTo("c-" + "  Chào cả nhà  ".hashCode());
        assertThat(first.get("senderName").asText()).isEqualTo("Ngọc");
        assertThat(first.get("images")).isEmpty();
        for (int i = 1; i <= 5; i++) {
            say(i % 2 == 0 ? maiToken : linhToken, "tin " + i);
        }

        JsonNode latest = page(maiToken, "?limit=3");
        assertThat(latest.get("messages")).hasSize(3);
        assertThat(latest.get("hasMore").asBoolean()).isTrue();
        // id tăng dần trong trang
        long a = latest.get("messages").get(0).get("id").asLong();
        long c = latest.get("messages").get(2).get("id").asLong();
        assertThat(a).isLessThan(c);
        assertThat(latest.get("messages").get(2).get("body").asText()).isEqualTo("tin 5");

        JsonNode older = page(maiToken, "?limit=50&before=" + a);
        assertThat(older.get("messages")).hasSize(3);
        assertThat(older.get("hasMore").asBoolean()).isFalse();
        assertThat(older.get("messages").get(0).get("body").asText()).isEqualTo("Chào cả nhà");
        assertThat(older.get("messages").get(0).get("mine").asBoolean()).isFalse();

        JsonNode newer = page(maiToken, "?after=" + a);
        assertThat(newer.get("messages")).hasSize(2);

        // Tin rỗng / quá dài
        send(post("/api/v1/trips/" + tripId + "/messages"), linhToken, Map.of("body", "   "), 400);
        send(post("/api/v1/trips/" + tripId + "/messages"), linhToken, Map.of("body", "x".repeat(2001)), 400);

        // Người ngoài chuyến
        String stranger = register("lan", "Lan");
        send(get("/api/v1/trips/" + tripId + "/messages"), stranger, null, 403);
        send(post("/api/v1/trips/" + tripId + "/messages"), stranger, Map.of("body", "hi"), 403);
    }

    @Test
    void editWindowAndDeleteRules() throws Exception {
        long id = say(maiToken, "Mai: 7h tập trung").get("id").asLong();

        send(put("/api/v1/messages/" + id), linhToken, Map.of("body", "sửa hộ"), 403);   // kể cả OWNER
        JsonNode edited = send(put("/api/v1/messages/" + id), maiToken, Map.of("body", "Mai: 6h30 tập trung"), 200);
        assertThat(edited.get("body").asText()).isEqualTo("Mai: 6h30 tập trung");
        assertThat(edited.get("editedAt").isNull()).isFalse();

        // Quá 15 phút → không sửa được
        jdbc.update("UPDATE trip_messages SET created_at = DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 16 MINUTE) WHERE id = ?", id);
        mvc.perform(auth(put("/api/v1/messages/" + id), maiToken)
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("body", "muộn"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MESSAGE_EDIT_EXPIRED"));
        JsonNode asMai = page(maiToken, "");
        assertThat(asMai.get("messages").get(0).get("canEdit").asBoolean()).isFalse();
        assertThat(asMai.get("messages").get(0).get("canDelete").asBoolean()).isTrue();

        // EDITOR không xóa được tin người khác; OWNER xóa được
        send(delete("/api/v1/messages/" + id), ngocToken, null, 403);
        JsonNode deleted = send(delete("/api/v1/messages/" + id), linhToken, null, 200);
        assertThat(deleted.get("deleted").asBoolean()).isTrue();
        assertThat(deleted.get("body").isNull()).isTrue();
        // Nội dung bị xóa hẳn khỏi DB
        assertThat(jdbc.queryForObject("SELECT body FROM trip_messages WHERE id = ?", String.class, id)).isNull();
        send(put("/api/v1/messages/" + id), maiToken, Map.of("body", "x"), 404);
        send(delete("/api/v1/messages/" + id), maiToken, null, 200);   // idempotent
        send(delete("/api/v1/messages/999999"), maiToken, null, 404);
    }

    @Test
    void unreadCountsIgnoreOwnAndDeletedMessagesAndNeverGoBack() throws Exception {
        say(linhToken, "1");
        long second = say(maiToken, "2").get("id").asLong();
        long third = say(maiToken, "3").get("id").asLong();
        say(ngocToken, "của ngọc");

        assertThat(send(get("/api/v1/trips/" + tripId + "/messages/unread"), ngocToken, null, 200)
                .get("unreadCount").asLong()).isZero();   // gửi tin = đã đọc tới tin đó
        assertThat(send(get("/api/v1/trips/" + tripId + "/messages/unread"), linhToken, null, 200)
                .get("unreadCount").asLong()).isEqualTo(3);

        send(delete("/api/v1/messages/" + third), maiToken, null, 200);
        assertThat(send(get("/api/v1/trips/" + tripId + "/messages/unread"), linhToken, null, 200)
                .get("unreadCount").asLong()).isEqualTo(2);

        JsonNode read = send(put("/api/v1/trips/" + tripId + "/messages/read"), linhToken,
                Map.of("lastReadId", second), 200);
        assertThat(read.get("unreadCount").asLong()).isEqualTo(1);   // còn tin của ngọc
        // Không lùi
        send(put("/api/v1/trips/" + tripId + "/messages/read"), linhToken, Map.of("lastReadId", 1), 200);
        JsonNode pageAsLinh = page(linhToken, "");
        assertThat(pageAsLinh.get("lastReadId").asLong()).isEqualTo(second);
        assertThat(pageAsLinh.get("unreadCount").asLong()).isEqualTo(1);
    }

    @Test
    void rateLimitReturns429() throws Exception {
        for (int i = 0; i < 10; i++) {
            say(maiToken, "spam " + i);
        }
        mvc.perform(auth(post("/api/v1/trips/" + tripId + "/messages"), maiToken)
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("body", "lần 11"))))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("CHAT_RATE_LIMITED"));
        say(linhToken, "người khác vẫn gửi được");
    }

    @Test
    void messagesSurviveWhenSenderLeavesAndTripDeletionCascades() throws Exception {
        say(ngocToken, "Mình rời nhóm nhé");
        send(delete("/api/v1/trips/" + tripId + "/members/" + ngoc), linhToken, null, 204);

        JsonNode p = page(maiToken, "");
        JsonNode m = p.get("messages").get(0);
        assertThat(m.get("senderLeft").asBoolean()).isTrue();
        assertThat(m.get("senderName").asText()).isEqualTo("Ngọc");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trip_chat_reads WHERE user_id = ?", Integer.class, ngoc))
                .isZero();   // mốc đã đọc tự xóa theo thành viên

        send(delete("/api/v1/trips/" + tripId), linhToken, null, 204);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trip_messages", Integer.class)).isZero();
        assertThat(linh).isNotEqualTo(mai);
    }
}
