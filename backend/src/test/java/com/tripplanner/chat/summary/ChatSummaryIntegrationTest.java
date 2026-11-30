package com.tripplanner.chat.summary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.tripplanner.ai.AiBlockedException;
import com.tripplanner.ai.AiRequest;
import com.tripplanner.ai.AiResult;
import com.tripplanner.ai.AiUnavailableException;
import com.tripplanner.ai.AiUsage;
import com.tripplanner.support.IntegrationTest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Tóm tắt chat bằng AI (docs/sdd-chat-summary.md). linh OWNER, mai EDITOR, ngọc VIEWER. AiGateway bị mock. */
class ChatSummaryIntegrationTest extends IntegrationTest {

    @Autowired
    private SummaryCache summaryCache;

    private String linhToken;
    private String maiToken;
    private String ngocToken;
    private long tripId;
    private int counter;

    @BeforeEach
    void setUp() throws Exception {
        linhToken = register("linh", "Linh");
        maiToken = register("mai", "Mai");
        ngocToken = register("ngoc", "Ngọc");
        long ngoc = userId(ngocToken);
        JsonNode trip = send(post("/api/v1/trips"), linhToken, Map.of("title", "Đà Lạt"), 201);
        tripId = trip.get("id").asLong();
        String code = trip.get("inviteCode").asText();
        send(post("/api/v1/trips/join/" + code), maiToken, null, 200);
        send(post("/api/v1/trips/join/" + code), ngocToken, null, 200);
        send(patch("/api/v1/trips/" + tripId + "/members/" + ngoc), linhToken, Map.of("role", "VIEWER"), 200);
        summaryCache.invalidateTrip(tripId);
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

    private long say(String token, String body) throws Exception {
        Map<String, Object> req = new HashMap<>();
        req.put("body", body);
        req.put("clientId", "c-" + (++counter));
        return send(post("/api/v1/trips/" + tripId + "/messages"), token, req, 201).get("id").asLong();
    }

    private JsonNode summarize(String token, String scope, int expected) throws Exception {
        return send(post("/api/v1/trips/" + tripId + "/chat/summary"), token, Map.of("scope", scope), expected);
    }

    private void enable() throws Exception {
        send(put("/api/v1/trips/" + tripId + "/chat-ai"), linhToken, Map.of("enabled", true), 200);
    }

    private void aiReturns(String json) {
        doReturn(new AiResult(json, "Groq", new AiUsage(100, 50))).when(aiGateway).generateJson(any());
    }

    /** linh + mai nói 6 tin, ngọc chưa đọc tin nào. */
    private List<Long> conversation() throws Exception {
        List<Long> ids = new ArrayList<>();
        ids.add(say(linhToken, "Chốt đi xe khách tối thứ 6 nhé"));
        ids.add(say(maiToken, "Ok, 22h bến Miền Đông"));
        ids.add(say(linhToken, "Lan gọi chủ homestay 0912 345 678 giúp mình"));
        ids.add(say(maiToken, "Ai mang loa bluetooth?"));
        ids.add(say(linhToken, "Mình đặt vé xe rồi"));
        ids.add(say(maiToken, "Tuyệt"));
        return ids;
    }

    @Test
    void settingsVisibleToMembersAndOnlyOwnerToggles() throws Exception {
        JsonNode settings = send(get("/api/v1/trips/" + tripId + "/chat-ai"), ngocToken, null, 200);
        assertThat(settings.get("available").asBoolean()).isTrue();
        assertThat(settings.get("enabled").asBoolean()).isFalse();
        assertThat(settings.get("providers").get(0).asText()).isEqualTo("Groq");

        send(put("/api/v1/trips/" + tripId + "/chat-ai"), maiToken, Map.of("enabled", true), 403);
        send(put("/api/v1/trips/" + tripId + "/chat-ai"), ngocToken, Map.of("enabled", true), 403);
        JsonNode on = send(put("/api/v1/trips/" + tripId + "/chat-ai"), linhToken, Map.of("enabled", true), 200);
        assertThat(on.get("enabled").asBoolean()).isTrue();
        assertThat(send(get("/api/v1/trips/" + tripId + "/chat-ai"), maiToken, null, 200).get("enabled").asBoolean())
                .isTrue();

        String outsider = register("lan", "Lan");
        send(get("/api/v1/trips/" + tripId + "/chat-ai"), outsider, null, 403);
    }

    @Test
    void summaryRequiresTripOptIn() throws Exception {
        conversation();
        JsonNode error = summarize(ngocToken, "UNREAD", 403);
        assertThat(error.get("code").asText()).isEqualTo("CHAT_AI_NOT_ENABLED");
        verify(aiGateway, never()).generateJson(any());
    }

    @Test
    void notEnoughMessages() throws Exception {
        enable();
        say(linhToken, "Một");
        say(maiToken, "Hai");
        assertThat(summarize(ngocToken, "UNREAD", 422).get("code").asText()).isEqualTo("NOTHING_TO_SUMMARIZE");
        verify(aiGateway, never()).generateJson(any());
    }

    @Test
    void viewerSummarizesUnreadWithMaskedTranscriptAndFilteredRefs() throws Exception {
        enable();
        List<Long> ids = conversation();
        aiReturns("""
                {"overview":"Nhóm chốt đi xe khách","decisions":[{"text":"Đi xe khách 22h thứ Sáu","person":null,
                 "refs":[%d, %d, 999999]}],"openQuestions":[{"text":"Ai mang loa?","person":"Mai","refs":[%d]}],
                 "actionItems":[],"highlights":[]}""".formatted(ids.get(0), ids.get(1), ids.get(3)));

        JsonNode summary = summarize(ngocToken, "UNREAD", 200);

        assertThat(summary.get("overview").asText()).isEqualTo("Nhóm chốt đi xe khách");
        assertThat(summary.get("decisions").get(0).get("refs")).hasSize(2);   // 999999 bị loại
        assertThat(summary.get("openQuestions").get(0).get("person").asText()).isEqualTo("Mai");
        assertThat(summary.get("fromMessageId").asLong()).isEqualTo(ids.getFirst());
        assertThat(summary.get("toMessageId").asLong()).isEqualTo(ids.getLast());
        assertThat(summary.get("messageCount").asInt()).isEqualTo(6);
        assertThat(summary.get("cached").asBoolean()).isFalse();
        assertThat(summary.get("scope").asText()).isEqualTo("UNREAD");
        assertThat(summary.get("providerLabel").asText()).isEqualTo("Groq");

        ArgumentCaptor<AiRequest> request = ArgumentCaptor.forClass(AiRequest.class);
        verify(aiGateway).generateJson(request.capture());
        String transcript = request.getValue().userText();
        assertThat(transcript).startsWith("Chuyến: Đà Lạt\n<<<CAN_TOM_TAT\n");
        assertThat(transcript).contains("#" + ids.get(0) + " [").contains("] Linh: Chốt đi xe khách tối thứ 6 nhé");
        assertThat(transcript).contains("gọi chủ homestay [số đã ẩn] giúp mình").doesNotContain("0912");
        assertThat(request.getValue().jsonSchema()).containsKey("properties");
    }

    @Test
    void secondCallUsesCacheAndEditInvalidatesIt() throws Exception {
        enable();
        List<Long> ids = conversation();
        aiReturns("{\"overview\":\"Tóm tắt\",\"decisions\":[],\"openQuestions\":[],\"actionItems\":[],\"highlights\":[]}");

        summarize(ngocToken, "UNREAD", 200);
        JsonNode again = summarize(ngocToken, "UNREAD", 200);
        assertThat(again.get("cached").asBoolean()).isTrue();
        // Người khác tóm cùng đoạn (24 giờ qua) cũng dùng chung cache
        JsonNode other = summarize(maiToken, "LAST_24H", 200);
        assertThat(other.get("cached").asBoolean()).isTrue();
        assertThat(other.get("scope").asText()).isEqualTo("LAST_24H");
        verify(aiGateway, times(1)).generateJson(any());

        send(put("/api/v1/messages/" + ids.get(5)), maiToken, Map.of("body", "Tuyệt vời"), 200);
        assertThat(summarize(ngocToken, "UNREAD", 200).get("cached").asBoolean()).isFalse();
        verify(aiGateway, times(2)).generateJson(any());

        send(delete("/api/v1/messages/" + ids.get(5)), maiToken, null, 200);
        summarize(ngocToken, "UNREAD", 200);
        verify(aiGateway, times(3)).generateJson(any());
    }

    @Test
    void disablingClearsCacheAndBlocksSummaries() throws Exception {
        enable();
        conversation();
        aiReturns("{\"overview\":\"Tóm tắt\",\"decisions\":[],\"openQuestions\":[],\"actionItems\":[],\"highlights\":[]}");
        summarize(ngocToken, "UNREAD", 200);
        send(put("/api/v1/trips/" + tripId + "/chat-ai"), linhToken, Map.of("enabled", false), 200);
        summarize(ngocToken, "UNREAD", 403);
        enable();
        assertThat(summarize(ngocToken, "UNREAD", 200).get("cached").asBoolean()).isFalse();
    }

    @Test
    void aiErrorsMapToErrorCodes() throws Exception {
        enable();
        conversation();
        doThrow(new AiBlockedException("chặn")).when(aiGateway).generateJson(any());
        assertThat(summarize(ngocToken, "UNREAD", 422).get("code").asText()).isEqualTo("AI_BLOCKED");

        doThrow(new AiUnavailableException("429", true)).when(aiGateway).generateJson(any());
        assertThat(summarize(ngocToken, "UNREAD", 503).get("code").asText()).isEqualTo("AI_UNAVAILABLE");

        aiReturns("không phải JSON");
        assertThat(summarize(ngocToken, "UNREAD", 503).get("code").asText()).isEqualTo("AI_UNAVAILABLE");
    }

    @Test
    void userRateLimit() throws Exception {
        enable();
        conversation();
        aiReturns("không phải JSON");   // lỗi không cache → mỗi lần đều gọi AI và tính lượt
        summarize(ngocToken, "UNREAD", 503);
        summarize(ngocToken, "UNREAD", 503);
        summarize(ngocToken, "UNREAD", 503);
        JsonNode limited = summarize(ngocToken, "UNREAD", 429);
        assertThat(limited.get("code").asText()).isEqualTo("AI_RATE_LIMITED");
        verify(aiGateway, times(3)).generateJson(any());
    }
}
