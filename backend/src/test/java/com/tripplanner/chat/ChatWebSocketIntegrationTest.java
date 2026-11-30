package com.tripplanner.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.tripplanner.support.IntegrationTest;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

/**
 * Bảo mật WebSocket của chat (docs/sdd-trip-chat.md 4.1) trên server thật (cổng ngẫu nhiên): token khi CONNECT,
 * Origin khi bắt tay, thành viên khi SUBSCRIBE, chỉ được SEND "đang gõ", bị loại khỏi nhóm thì phiên bị đóng.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ChatWebSocketIntegrationTest extends IntegrationTest {

    private static final String ORIGIN = "http://localhost:5173";

    @LocalServerPort
    private int port;

    private WebSocketStompClient client;
    private String linhToken;
    private String ngocToken;
    private String outsiderToken;
    private long tripId;
    private long ngoc;

    @BeforeEach
    void setUp() throws Exception {
        client = new WebSocketStompClient(new StandardWebSocketClient());
        MappingJackson2MessageConverter converter = new MappingJackson2MessageConverter();
        converter.setObjectMapper(objectMapper);
        client.setMessageConverter(converter);

        linhToken = register("linh", "Linh");
        ngocToken = register("ngoc", "Ngọc");
        outsiderToken = register("lan", "Lan");
        ngoc = userId(ngocToken);
        JsonNode trip = read(mvc.perform(auth(post("/api/v1/trips"), linhToken)
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("title", "Đà Lạt"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        tripId = trip.get("id").asLong();
        mvc.perform(auth(post("/api/v1/trips/join/" + trip.get("inviteCode").asText()), ngocToken))
                .andExpect(status().isOk());
        mvc.perform(auth(patch("/api/v1/trips/" + tripId + "/members/" + ngoc), linhToken)
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("role", "VIEWER"))))
                .andExpect(status().isOk());
    }

    @AfterEach
    void tearDown() {
        client.stop();
    }

    private String url() {
        return "ws://localhost:" + port + "/ws/chat";
    }

    private StompSession connect(String token, String origin) throws Exception {
        WebSocketHttpHeaders http = new WebSocketHttpHeaders();
        http.setOrigin(origin);
        StompHeaders stomp = new StompHeaders();
        if (token != null) {
            stomp.add("Authorization", "Bearer " + token);
        }
        return client.connectAsync(url(), http, stomp, new StompSessionHandlerAdapter() {
        }).get(5, TimeUnit.SECONDS);
    }

    private BlockingQueue<JsonNode> subscribe(StompSession session, long trip) {
        BlockingQueue<JsonNode> events = new LinkedBlockingQueue<>();
        session.subscribe("/topic/trips/" + trip + "/chat", new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return JsonNode.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                events.add((JsonNode) payload);
            }
        });
        return events;
    }

    /** Phiên bị server đóng trong vòng vài giây. */
    private static boolean closedWithin(StompSession session, long millis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < deadline) {
            if (!session.isConnected()) {
                return true;
            }
            Thread.sleep(100);
        }
        return !session.isConnected();
    }

    private void postMessage(String token, String body) throws Exception {
        mvc.perform(auth(post("/api/v1/trips/" + tripId + "/messages"), token)
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("body", body))))
                .andExpect(status().isCreated());
    }

    @Test
    void memberReceivesNewMessagesAfterCommit() throws Exception {
        StompSession session = connect(ngocToken, ORIGIN);
        BlockingQueue<JsonNode> events = subscribe(session, tripId);
        Thread.sleep(300);   // chờ SUBSCRIBE tới server

        postMessage(linhToken, "Mai 7h tập trung nhé");

        JsonNode event = events.poll(5, TimeUnit.SECONDS);
        assertThat(event).isNotNull();
        assertThat(event.get("type").asText()).isEqualTo("NEW");
        assertThat(event.at("/message/body").asText()).isEqualTo("Mai 7h tập trung nhé");
        assertThat(event.at("/message/senderName").asText()).isEqualTo("Linh");
        // Bản phát cho cả phòng: không mang quyền của người xem
        assertThat(event.at("/message/mine").asBoolean()).isFalse();
        assertThat(event.at("/message/canDelete").asBoolean()).isFalse();
        session.disconnect();
    }

    @Test
    void connectWithoutOrWithBadTokenIsRejected() {
        assertThatThrownBy(() -> {
            StompSession s = connect(null, ORIGIN);
            if (closedWithin(s, 3000)) {
                throw new IllegalStateException("closed");
            }
        }).isNotNull();
        assertThatThrownBy(() -> {
            StompSession s = connect("not-a-jwt", ORIGIN);
            if (closedWithin(s, 3000)) {
                throw new IllegalStateException("closed");
            }
        }).isNotNull();
    }

    @Test
    void foreignOriginIsRejectedAtHandshake() {
        assertThatThrownBy(() -> connect(ngocToken, "https://evil.example")).isNotNull();
    }

    @Test
    void subscribingToAnotherTripClosesTheSession() throws Exception {
        StompSession session = connect(outsiderToken, ORIGIN);
        BlockingQueue<JsonNode> events = subscribe(session, tripId);
        assertThat(closedWithin(session, 3000)).isTrue();
        postMessage(linhToken, "bí mật");
        assertThat(events.poll(1, TimeUnit.SECONDS)).isNull();
    }

    @Test
    void sendingAnythingButTypingClosesTheSession() throws Exception {
        StompSession session = connect(ngocToken, ORIGIN);
        subscribe(session, tripId);
        Thread.sleep(300);
        session.send("/app/trips/" + tripId + "/messages", Map.of("body", "lách REST"));
        assertThat(closedWithin(session, 3000)).isTrue();
    }

    @Test
    void typingIsBroadcastToTheRoom() throws Exception {
        StompSession listener = connect(linhToken, ORIGIN);
        BlockingQueue<JsonNode> events = subscribe(listener, tripId);
        StompSession typist = connect(ngocToken, ORIGIN);
        subscribe(typist, tripId);
        Thread.sleep(300);

        StompHeaders headers = new StompHeaders();
        headers.setDestination("/app/trips/" + tripId + "/typing");
        typist.send(headers, Map.of());

        JsonNode event = events.poll(5, TimeUnit.SECONDS);
        assertThat(event).isNotNull();
        assertThat(event.get("type").asText()).isEqualTo("TYPING");
        assertThat(event.get("userId").asLong()).isEqualTo(ngoc);
        assertThat(event.get("userName").asText()).isEqualTo("Ngọc");
        assertThat(StompCommand.SEND).isNotNull();
    }

    @Test
    void removedMemberIsDisconnected() throws Exception {
        StompSession session = connect(ngocToken, ORIGIN);
        subscribe(session, tripId);
        Thread.sleep(300);

        mvc.perform(auth(delete("/api/v1/trips/" + tripId + "/members/" + ngoc), linhToken))
                .andExpect(status().isNoContent());

        assertThat(closedWithin(session, 3000)).isTrue();
    }

    @Test
    void logoutAllDisconnectsEverySession() throws Exception {
        List<StompSession> sessions = List.of(connect(ngocToken, ORIGIN), connect(ngocToken, ORIGIN));
        sessions.forEach(s -> subscribe(s, tripId));
        Thread.sleep(300);

        mvc.perform(auth(post("/api/v1/auth/logout-all"), ngocToken)).andExpect(status().isNoContent());

        for (StompSession s : sessions) {
            assertThat(closedWithin(s, 3000)).isTrue();
        }
    }
}
