package com.tripplanner.chat.ws;

import com.tripplanner.chat.ChatBroadcaster;
import com.tripplanner.chat.dto.ChatDtos.ChatEvent;
import com.tripplanner.user.UserRepository;
import java.security.Principal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.stereotype.Controller;

/**
 * "Đang gõ…" (docs/sdd-trip-chat.md 3.1): khung SEND duy nhất được phép. Interceptor đã kiểm người gửi đang nghe đúng
 * chuyến; ở đây chỉ giới hạn mỗi người mỗi chuyến tối đa 1 lần / 2 giây rồi phát TYPING cho cả phòng.
 */
@Controller
@ConditionalOnProperty(prefix = "app.chat", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ChatTypingController {

    static final Duration THROTTLE = Duration.ofSeconds(2);
    private static final int MAX_KEYS = 2_000;

    private final ChatBroadcaster broadcaster;
    private final UserRepository userRepository;
    private final Clock clock;
    private final Map<String, Instant> last = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Instant> eldest) {
            return size() > MAX_KEYS;
        }
    };

    public ChatTypingController(ChatBroadcaster broadcaster, UserRepository userRepository, Clock clock) {
        this.broadcaster = broadcaster;
        this.userRepository = userRepository;
        this.clock = clock;
    }

    @MessageMapping("/trips/{tripId}/typing")
    public void typing(@DestinationVariable Long tripId, Principal principal) {
        if (!(principal instanceof ChatChannelInterceptor.ChatPrincipal chat)) {
            return;
        }
        if (!allow(chat.userId() + ":" + tripId)) {
            return;
        }
        userRepository.findById(chat.userId()).ifPresent(user ->
                broadcaster.publishAfterCommit(tripId,
                        new ChatEvent("TYPING", null, user.getId(), user.getDisplayName())));
    }

    private synchronized boolean allow(String key) {
        Instant now = clock.instant();
        Instant prev = last.get(key);
        if (prev != null && prev.plus(THROTTLE).isAfter(now)) {
            return false;
        }
        last.put(key, now);
        return true;
    }
}
