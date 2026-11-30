package com.tripplanner.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.tripplanner.chat.link.LinkPreviewSource.Fetched;
import com.tripplanner.media.ImageType;
import com.tripplanner.media.StorageService;
import com.tripplanner.media.StorageService.ObjectInfo;
import com.tripplanner.media.StorageService.StoredObject;
import com.tripplanner.support.IntegrationTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Đợt C2 (docs/sdd-trip-chat.md 5): ảnh riêng tư trong chat + xem trước link. linh OWNER, mai EDITOR. */
class ChatAttachmentIntegrationTest extends IntegrationTest {

    /** PNG 1×1 hợp lệ (8 byte chữ ký + IHDR 2×3). */
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 'I', 'H', 'D',
            'R', 0, 0, 0, 2, 0, 0, 0, 3, 8, 2, 0, 0, 0, 0, 0, 0, 0};

    @MockitoBean
    private StorageService storage;

    @Autowired
    private ChatImageService imageService;

    private String linhToken;
    private String maiToken;
    private String outsiderToken;
    private long tripId;
    private long otherTripId;

    @BeforeEach
    void setUp() throws Exception {
        linhToken = register("linh", "Linh");
        maiToken = register("mai", "Mai");
        outsiderToken = register("lan", "Lan");
        JsonNode trip = postJson("/api/v1/trips", linhToken, Map.of("title", "Phú Quốc"), 201);
        tripId = trip.get("id").asLong();
        postJson("/api/v1/trips/join/" + trip.get("inviteCode").asText(), maiToken, null, 200);
        otherTripId = postJson("/api/v1/trips", outsiderToken, Map.of("title", "Chuyến khác"), 201).get("id").asLong();
        given(storage.existsPrivate(anyString())).willReturn(true);
        given(storage.publicUrl(anyString())).willAnswer(inv -> "http://minio/public/" + inv.getArgument(0));
    }

    private JsonNode postJson(String url, String token, Object body, int expected) throws Exception {
        var r = auth(post(url), token);
        if (body != null) {
            r = r.contentType(MediaType.APPLICATION_JSON).content(json(body));
        }
        String s = mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return s.isEmpty() ? null : read(s);
    }

    private String upload(String token, long trip) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", PNG);
        JsonNode res = read(mvc.perform(auth(multipart("/api/v1/trips/" + trip + "/chat-images").file(file), token))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        assertThat(res.get("width").asInt()).isEqualTo(2);
        assertThat(res.get("height").asInt()).isEqualTo(3);
        return res.get("imageKey").asText();
    }

    private JsonNode send(String token, String body, List<String> keys, int expected) throws Exception {
        Map<String, Object> req = new HashMap<>();
        req.put("body", body);
        req.put("imageKeys", keys);
        return postJson("/api/v1/trips/" + tripId + "/messages", token, req, expected);
    }

    private JsonNode latest(String token) throws Exception {
        JsonNode page = read(mvc.perform(auth(get("/api/v1/trips/" + tripId + "/messages"), token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode messages = page.get("messages");
        return messages.get(messages.size() - 1);
    }

    @Test
    void uploadsToPrivateBucketAndOnlyMembersCanView() throws Exception {
        String key = upload(maiToken, tripId);
        assertThat(key).matches("chat/" + tripId + "/[0-9a-f-]{36}_2x3\\.png");
        verify(storage).putPrivate(eq(key), any(), eq("image/png"));

        // Ảnh không cần chữ
        JsonNode msg = send(maiToken, "  ", List.of(key), 201);
        assertThat(msg.get("body").isNull()).isTrue();
        assertThat(msg.get("images")).hasSize(1);
        assertThat(msg.get("images").get(0).get("width").asInt()).isEqualTo(2);
        long id = msg.get("id").asLong();

        given(storage.getPrivate(key)).willReturn(new StoredObject(PNG, "image/png"));
        mvc.perform(auth(get("/api/v1/messages/" + id + "/images/0"), linhToken))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/png"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("private")))
                .andExpect(content().bytes(PNG));
        mvc.perform(auth(get("/api/v1/messages/" + id + "/images/0"), outsiderToken)).andExpect(status().isForbidden());
        mvc.perform(auth(get("/api/v1/messages/" + id + "/images/1"), linhToken)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/messages/" + id + "/images/0")).andExpect(status().isUnauthorized());

        // Người ngoài không tải ảnh lên chuyến này được; file không phải ảnh bị từ chối
        mvc.perform(auth(multipart("/api/v1/trips/" + tripId + "/chat-images")
                        .file(new MockMultipartFile("file", "a.png", "image/png", PNG)), outsiderToken))
                .andExpect(status().isForbidden());
        mvc.perform(auth(multipart("/api/v1/trips/" + tripId + "/chat-images")
                        .file(new MockMultipartFile("file", "a.png", "image/png", "<svg/>".getBytes())), maiToken))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void rejectsForeignReusedForgedOrTooManyKeys() throws Exception {
        String foreign = upload(outsiderToken, otherTripId);
        send(maiToken, "lấy ảnh chuyến khác", List.of(foreign), 400);

        String key = upload(maiToken, tripId);
        send(maiToken, "lần 1", List.of(key), 201);
        send(linhToken, "dùng lại key", List.of(key), 400);

        send(maiToken, "x", List.of("chat/" + tripId + "/../../documents/1/a.pdf"), 400);
        send(maiToken, "x", List.of("chat/" + tripId + "/00000000-0000-0000-0000-000000000000.gif"), 400);

        String gone = upload(maiToken, tripId);
        given(storage.existsPrivate(gone)).willReturn(false);
        send(maiToken, "object không có thật", List.of(gone), 400);

        List<String> five = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            five.add(upload(linhToken, tripId));
        }
        send(linhToken, "5 ảnh", five, 400);
        send(linhToken, "", List.of(), 400);   // không chữ, không ảnh
    }

    @Test
    void deletingMessageOrTripRemovesObjectsAfterCommit() throws Exception {
        String a = upload(maiToken, tripId);
        String b = upload(maiToken, tripId);
        long id = send(maiToken, "2 ảnh", List.of(a, b), 201).get("id").asLong();

        JsonNode deleted = read(mvc.perform(auth(delete("/api/v1/messages/" + id), maiToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(deleted.get("images")).isEmpty();
        verify(storage).deletePrivate(a);
        verify(storage).deletePrivate(b);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trip_message_images", Integer.class)).isZero();

        String c = upload(linhToken, tripId);
        send(linhToken, "ảnh cuối", List.of(c), 201);
        mvc.perform(auth(delete("/api/v1/trips/" + tripId), linhToken)).andExpect(status().isNoContent());
        verify(storage).deletePrivate(c);
    }

    @Test
    void cleansOnlyOldUnsentUploads() throws Exception {
        String sent = upload(maiToken, tripId);
        send(maiToken, "đã gửi", List.of(sent), 201);
        String orphanOld = "chat/" + tripId + "/11111111-1111-1111-1111-111111111111.png";
        String orphanNew = "chat/" + tripId + "/22222222-2222-2222-2222-222222222222.png";
        Instant old = Instant.now().minusSeconds(3 * 24 * 3600);
        given(storage.listPrivate("chat/")).willReturn(List.of(new ObjectInfo(sent, old),
                new ObjectInfo(orphanOld, old), new ObjectInfo(orphanNew, Instant.now())));

        assertThat(imageService.cleanupOrphansOnce()).isEqualTo(1);
        verify(storage).deletePrivate(orphanOld);
        verify(storage, never()).deletePrivate(sent);
        verify(storage, never()).deletePrivate(orphanNew);
    }

    // ---------------------------------------------------------------- link preview

    private JsonNode waitForLink(String token, String expectedStatus) throws Exception {
        JsonNode link = null;
        for (int i = 0; i < 50; i++) {
            link = latest(token).get("link");
            if (link != null && link.get("status").asText().equals(expectedStatus)) {
                return link;
            }
            Thread.sleep(100);
        }
        return link;
    }

    @Test
    void fetchesPreviewOnceAndStoresThumbnailPublicly() throws Exception {
        byte[] jpg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0, 0, 0};
        given(linkPreviewSource.fetch("https://www.foody.vn/da-lat/lau")).willReturn(
                new Fetched("Foody", "Lẩu gà lá é", "Ngon", null, jpg, ImageType.JPEG));

        JsonNode msg = send(maiToken, "Ăn đây nhé https://www.foody.vn/da-lat/lau?utm_source=zalo.", null, 201);
        assertThat(msg.at("/link/status").asText()).isEqualTo("PENDING");
        assertThat(msg.at("/link/url").asText()).isEqualTo("https://www.foody.vn/da-lat/lau");

        JsonNode link = waitForLink(linhToken, "OK");
        assertThat(link.get("title").asText()).isEqualTo("Lẩu gà lá é");
        assertThat(link.get("siteName").asText()).isEqualTo("Foody");
        assertThat(link.get("imageUrl").asText()).startsWith("http://minio/public/link-thumb/").endsWith(".jpg");
        verify(storage).put(startsWith("link-thumb/"), eq(jpg), eq("image/jpeg"));

        // Gửi lại cùng link: dùng cache, không tải lại
        JsonNode again = send(linhToken, "https://www.foody.vn/da-lat/lau#menu", null, 201);
        assertThat(again.at("/link/status").asText()).isEqualTo("OK");
        verify(linkPreviewSource, timeout(500).times(1)).fetch(anyString());
    }

    @Test
    void youtubeImageIsDirectAndFailuresBecomeFailed() throws Exception {
        given(linkPreviewSource.fetch("https://youtu.be/dQw4w9WgXcQ")).willReturn(new Fetched("YouTube", "Video",
                "Kênh", "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", null, null));
        send(maiToken, "https://youtu.be/dQw4w9WgXcQ?si=share", null, 201);
        JsonNode yt = waitForLink(maiToken, "OK");
        assertThat(yt.get("imageUrl").asText()).isEqualTo("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg");
        verify(storage, never()).put(anyString(), any(), anyString());

        given(linkPreviewSource.fetch("https://broken.example/")).willThrow(new java.io.IOException("timeout"));
        send(maiToken, "https://broken.example", null, 201);
        JsonNode failed = waitForLink(maiToken, "FAILED");
        assertThat(failed.get("status").asText()).isEqualTo("FAILED");
        assertThat(failed.get("title").isNull()).isTrue();

        // PENDING kẹt quá 2 phút (server khởi động lại giữa chừng) trả về là FAILED
        jdbc.update("UPDATE link_previews SET status = 'PENDING', fetched_at = DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 5 MINUTE)");
        assertThat(latest(maiToken).at("/link/status").asText()).isEqualTo("FAILED");

        // Sửa tin bỏ link → không còn thẻ
        long id = latest(maiToken).get("id").asLong();
        JsonNode edited = read(mvc.perform(auth(put("/api/v1/messages/" + id), maiToken)
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("body", "thôi không gửi link"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(edited.get("link").isNull()).isTrue();
    }
}
