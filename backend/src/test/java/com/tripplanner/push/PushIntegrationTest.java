package com.tripplanner.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.tripplanner.notification.NotificationEventListener;
import com.tripplanner.notification.NotificationMedium;
import com.tripplanner.notification.NotificationOutbox;
import com.tripplanner.notification.NotificationOutbox.NewNotification;
import com.tripplanner.notification.NotificationType;
import com.tripplanner.notification.event.ChatMessagePosted;
import com.tripplanner.push.WebPushSender.Message;
import com.tripplanner.push.WebPushSender.Outcome;
import com.tripplanner.push.WebPushSender.Result;
import com.tripplanner.support.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

class PushIntegrationTest extends IntegrationTest {

    private static final String P256DH =
            "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
    private static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";
    private static final String ANDROID_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 "
            + "Mobile Safari/537.36";

    @Autowired
    private PushDispatcher dispatcher;

    @Autowired
    private NotificationOutbox outbox;

    @Autowired
    private NotificationEventListener listener;

    private String linhToken;
    private long linh;
    private long tripId;
    private String inviteCode;

    @BeforeEach
    void setUp() throws Exception {
        linhToken = register("linh", "Linh");
        linh = userId(linhToken);
        JsonNode trip = read(mvc.perform(auth(post("/api/v1/trips"), linhToken)
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("title", "Đà Lạt"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        tripId = trip.get("id").asLong();
        inviteCode = trip.get("inviteCode").asText();
        jdbc.update("DELETE FROM notifications");
    }

    @Test
    void configExposesThePublicKey() throws Exception {
        mvc.perform(auth(get("/api/v1/push/config"), linhToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.vapidPublicKey").value(VapidSignerTest.PUBLIC_KEY));
    }

    @Test
    void subscribeIsAnUpsertAndMovesSharedDevicesToTheNewUser() throws Exception {
        subscribe(linhToken, "https://fcm.googleapis.com/fcm/send/device-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deviceLabel").value("Điện thoại Android · Chrome"));
        subscribe(linhToken, "https://fcm.googleapis.com/fcm/send/device-1").andExpect(status().isOk());
        assertThat(count("SELECT COUNT(*) FROM push_subscriptions")).isEqualTo(1);

        String maiToken = register("mai", "Mai");
        subscribe(maiToken, "https://fcm.googleapis.com/fcm/send/device-1").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT user_id FROM push_subscriptions", Long.class))
                .isEqualTo(userId(maiToken));
        mvc.perform(auth(get("/api/v1/push/subscriptions"), linhToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void rejectsForeignHostsAndBadKeys() throws Exception {
        subscribe(linhToken, "https://evil.example.com/push")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PUSH_SUBSCRIPTION"));
        mvc.perform(auth(put("/api/v1/push/subscriptions"), linhToken).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("endpoint", "https://fcm.googleapis.com/fcm/send/x",
                                "keys", Map.of("p256dh", "AAAA", "auth", AUTH)))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PUSH_SUBSCRIPTION"));
    }

    @Test
    void onlyOwnDevicesCanBeDeleted() throws Exception {
        long id = read(subscribe(linhToken, "https://fcm.googleapis.com/fcm/send/d1").andReturn().getResponse()
                .getContentAsString()).get("id").asLong();
        String maiToken = register("mai", "Mai");
        mvc.perform(auth(delete("/api/v1/push/subscriptions/" + id), maiToken))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PUSH_DEVICE_NOT_FOUND"));
        mvc.perform(auth(delete("/api/v1/push/subscriptions/" + id), linhToken)).andExpect(status().isNoContent());
        assertThat(count("SELECT COUNT(*) FROM push_subscriptions")).isZero();
    }

    @Test
    void logoutEverywhereRemovesAllDevices() throws Exception {
        subscribe(linhToken, "https://fcm.googleapis.com/fcm/send/d1");
        subscribe(linhToken, "https://web.push.apple.com/d2");
        mvc.perform(auth(post("/api/v1/auth/logout-all"), linhToken)).andExpect(status().is2xxSuccessful());
        assertThat(count("SELECT COUNT(*) FROM push_subscriptions")).isZero();
    }

    @Test
    void testPushGoesToEveryDeviceAndDropsGoneOnes() throws Exception {
        subscribe(linhToken, "https://fcm.googleapis.com/fcm/send/alive");
        subscribe(linhToken, "https://fcm.googleapis.com/fcm/send/gone");
        given(webPushSender.send(any())).willAnswer(inv -> {
            Message m = inv.getArgument(0);
            return Result.of(m.endpoint().endsWith("gone") ? Outcome.GONE : Outcome.DELIVERED, 201);
        });

        mvc.perform(auth(post("/api/v1/push/test"), linhToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.delivered").value(1))
                .andExpect(jsonPath("$.devices").value(2));
        assertThat(count("SELECT COUNT(*) FROM push_subscriptions")).isEqualTo(1);
    }

    // ---------------------------------------------------------------- PushDispatcher

    @Test
    void dispatcherSendsEncryptablePayloadAndMarksSent() throws Exception {
        subscribe(linhToken, "https://fcm.googleapis.com/fcm/send/d1");
        given(webPushSender.send(any())).willReturn(Result.of(Outcome.DELIVERED, 201));
        long id = enqueuePush(NotificationType.MEMBER_JOINED, Map.of("tripTitle", "Đà Lạt", "memberName", "Mai"),
                null);

        assertThat(dispatcher.runOnce().sent()).isEqualTo(1);
        assertThat(rowStatus(id)).isEqualTo("SENT");
        ArgumentCaptor<Message> captor = ArgumentCaptor.forClass(Message.class);
        verify(webPushSender).send(captor.capture());
        JsonNode payload = read(new String(captor.getValue().payload(), StandardCharsets.UTF_8));
        assertThat(payload.get("uid").asLong()).isEqualTo(linh);
        assertThat(payload.get("title").asText()).isEqualTo("Đà Lạt");
        assertThat(payload.get("body").asText()).isEqualTo("Mai đã tham gia nhóm");
        assertThat(payload.get("url").asText()).isEqualTo("/trips/" + tripId + "?tab=overview");
        assertThat(captor.getValue().p256dh()).isEqualTo(P256DH);
    }

    @Test
    void goneDevicesAreRemovedAndRetriesBackOff() throws Exception {
        subscribe(linhToken, "https://fcm.googleapis.com/fcm/send/d1");
        given(webPushSender.send(any())).willReturn(Result.of(Outcome.RETRY, 503));
        long retried = enqueuePush(NotificationType.MEMBER_JOINED, Map.of("memberName", "Mai"), null);

        assertThat(dispatcher.runOnce().retried()).isEqualTo(1);
        assertThat(rowStatus(retried)).isEqualTo("PENDING");
        assertThat(count("SELECT attempts FROM notifications WHERE id = " + retried)).isEqualTo(1);

        jdbc.update("DELETE FROM notifications");
        given(webPushSender.send(any())).willReturn(Result.of(Outcome.GONE, 410));
        long gone = enqueuePush(NotificationType.MEMBER_JOINED, Map.of("memberName", "Mai"), null);
        assertThat(dispatcher.runOnce().skipped()).isEqualTo(1);
        assertThat(rowStatus(gone)).isEqualTo("SKIPPED");
        assertThat(count("SELECT COUNT(*) FROM push_subscriptions")).isZero();
    }

    @Test
    void expiredMutedOrSwitchedOffRowsAreSkipped() throws Exception {
        subscribe(linhToken, "https://fcm.googleapis.com/fcm/send/d1");
        long expired = enqueuePush(NotificationType.COUNTDOWN, Map.of("pushTitle", "x"),
                Instant.now().minusSeconds(60));
        jdbc.update("""
                INSERT INTO user_notification_prefs (user_id, email_enabled, countdown_enabled, member_enabled,
                    expense_enabled, push_expense_enabled, updated_at)
                VALUES (?, TRUE, TRUE, TRUE, TRUE, FALSE, UTC_TIMESTAMP(6))
                """, linh);
        long off = enqueuePush(NotificationType.EXPENSE_ADDED, Map.of("actorName", "Mai"), null);
        jdbc.update("INSERT INTO trip_notification_mutes (trip_id, user_id, created_at) VALUES (?, ?, UTC_TIMESTAMP(6))",
                tripId, linh);
        long muted = enqueuePush(NotificationType.MEMBER_JOINED, Map.of("memberName", "Mai"), null);

        assertThat(dispatcher.runOnce().skipped()).isEqualTo(3);
        assertThat(lastError(expired)).isEqualTo("EXPIRED");
        assertThat(lastError(off)).isEqualTo("CATEGORY_DISABLED");
        assertThat(lastError(muted)).isEqualTo("TRIP_MUTED");
        verify(webPushSender, never()).send(any());
    }

    @Test
    void eventsCreateAPushRowForMembersWithADevice() throws Exception {
        subscribe(linhToken, "https://fcm.googleapis.com/fcm/send/d1");
        String maiToken = register("mai", "Mai");
        mvc.perform(auth(post("/api/v1/trips/join/" + inviteCode), maiToken)).andExpect(status().isOk());

        // Linh chưa xác minh email nên chỉ có dòng push
        assertThat(jdbc.queryForList("SELECT medium FROM notifications WHERE user_id = ?", String.class, linh))
                .containsExactly("PUSH");
        given(webPushSender.send(any())).willReturn(Result.of(Outcome.DELIVERED, 201));
        assertThat(dispatcher.runOnce().sent()).isEqualTo(1);
        verify(webPushSender, times(1)).send(any());
    }

    @Test
    void chatMessagesArePushedThenCoalescedFor30Seconds() throws Exception {
        subscribe(linhToken, "https://fcm.googleapis.com/fcm/send/d1");
        String maiToken = register("mai", "Mai");
        mvc.perform(auth(post("/api/v1/trips/join/" + inviteCode), maiToken)).andExpect(status().isOk());
        jdbc.update("DELETE FROM notifications");
        given(webPushSender.send(any())).willReturn(Result.of(Outcome.DELIVERED, 201));

        say(maiToken, "chào cả nhà");
        assertThat(dispatcher.runOnce().sent()).isEqualTo(1);
        ArgumentCaptor<Message> first = ArgumentCaptor.forClass(Message.class);
        verify(webPushSender).send(first.capture());
        JsonNode payload = read(new String(first.getValue().payload(), StandardCharsets.UTF_8));
        assertThat(payload.get("title").asText()).isEqualTo("💬 Đà Lạt");
        assertThat(payload.get("body").asText()).isEqualTo("Mai: chào cả nhà");
        assertThat(payload.get("url").asText()).isEqualTo("/trips/" + tripId + "?tab=chat");

        // 3 tin tiếp theo trong 30 giây → 1 dòng chờ, chưa tới giờ gửi
        say(maiToken, "ai đi");
        say(maiToken, "ok 22h");
        say(maiToken, "nhé");
        assertThat(count("SELECT COUNT(*) FROM notifications WHERE status = 'PENDING' AND type = 'CHAT_MESSAGES'"))
                .isEqualTo(1);
        assertThat(dispatcher.runOnce().sent()).isZero();

        jdbc.update("UPDATE notifications SET send_after = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND WHERE status = 'PENDING'");
        assertThat(dispatcher.runOnce().sent()).isEqualTo(1);
        ArgumentCaptor<Message> all = ArgumentCaptor.forClass(Message.class);
        verify(webPushSender, times(2)).send(all.capture());
        JsonNode merged = read(new String(all.getAllValues().get(1).payload(), StandardCharsets.UTF_8));
        assertThat(merged.get("body").asText()).isEqualTo("Mai: nhé · và 2 tin khác");
        // Người gửi không nhận thông báo tin của chính mình
        assertThat(count("SELECT COUNT(*) FROM notifications WHERE user_id = " + userId(maiToken))).isZero();
    }

    @Test
    void noChatPushForPeopleWatchingTheRoomOrWithChatOff() throws Exception {
        subscribe(linhToken, "https://fcm.googleapis.com/fcm/send/d1");
        String maiToken = register("mai", "Mai");
        mvc.perform(auth(post("/api/v1/trips/join/" + inviteCode), maiToken)).andExpect(status().isOk());
        jdbc.update("DELETE FROM notifications");
        long mai = userId(maiToken);

        // Linh đang mở phòng chat
        listener.onChatMessagePosted(new ChatMessagePosted(tripId, 1L, mai, "hi", 0, Set.of(linh)));
        assertThat(count("SELECT COUNT(*) FROM notifications")).isZero();

        // Linh tắt thông báo chat
        mvc.perform(auth(put("/api/v1/users/me/notification-settings"), linhToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("emailEnabled", true, "countdownEnabled", true, "memberEnabled", true,
                                "expenseEnabled", true, "pushChatEnabled", false, "pushHideContent", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pushChatEnabled").value(false))
                .andExpect(jsonPath("$.pushHideContent").value(true));
        say(maiToken, "hi");
        assertThat(count("SELECT COUNT(*) FROM notifications")).isZero();
    }

    @Test
    void hiddenContentPushShowsOnlyTheCount() throws Exception {
        subscribe(linhToken, "https://fcm.googleapis.com/fcm/send/d1");
        String maiToken = register("mai", "Mai");
        mvc.perform(auth(post("/api/v1/trips/join/" + inviteCode), maiToken)).andExpect(status().isOk());
        jdbc.update("DELETE FROM notifications");
        jdbc.update("""
                INSERT INTO user_notification_prefs (user_id, email_enabled, countdown_enabled, member_enabled,
                    expense_enabled, push_hide_content, updated_at)
                VALUES (?, TRUE, TRUE, TRUE, TRUE, TRUE, UTC_TIMESTAMP(6))
                """, linh);
        given(webPushSender.send(any())).willReturn(Result.of(Outcome.DELIVERED, 201));

        say(maiToken, "mật khẩu wifi là 123");
        assertThat(dispatcher.runOnce().sent()).isEqualTo(1);
        ArgumentCaptor<Message> captor = ArgumentCaptor.forClass(Message.class);
        verify(webPushSender).send(captor.capture());
        String json = new String(captor.getValue().payload(), StandardCharsets.UTF_8);
        assertThat(read(json).get("body").asText()).isEqualTo("Có tin nhắn mới");
        assertThat(json).doesNotContain("wifi").doesNotContain("Mai");
    }

    private void say(String token, String body) throws Exception {
        mvc.perform(auth(post("/api/v1/trips/" + tripId + "/messages"), token)
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("body", body))))
                .andExpect(status().isCreated());
    }

    // ---------------------------------------------------------------- helpers

    private org.springframework.test.web.servlet.ResultActions subscribe(String token, String endpoint)
            throws Exception {
        return mvc.perform(auth(put("/api/v1/push/subscriptions"), token)
                .header("User-Agent", ANDROID_UA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("endpoint", endpoint, "keys", Map.of("p256dh", P256DH, "auth", AUTH)))));
    }

    private long enqueuePush(NotificationType type, Map<String, ?> payload, Instant expiresAt) {
        assertThat(outbox.enqueue(new NewNotification(linh, tripId, type, payload, null, null,
                Instant.now().minusSeconds(5), NotificationMedium.PUSH, expiresAt))).isTrue();
        return jdbc.queryForObject("SELECT MAX(id) FROM notifications", Long.class);
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private String rowStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM notifications WHERE id = ?", String.class, id);
    }

    private String lastError(long id) {
        return jdbc.queryForObject("SELECT last_error FROM notifications WHERE id = ?", String.class, id);
    }
}
