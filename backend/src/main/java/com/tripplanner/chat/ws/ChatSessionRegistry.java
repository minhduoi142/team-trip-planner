package com.tripplanner.chat.ws;

import com.tripplanner.common.BusinessException;
import com.tripplanner.common.ErrorCode;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

/**
 * Sổ phiên WebSocket của chat (docs/sdd-trip-chat.md 4.1): giữ tham chiếu WebSocketSession để server CHỦ ĐỘNG đóng
 * được (token hết hạn, bị loại khỏi nhóm, đăng xuất mọi thiết bị) và đếm kết nối để giới hạn RAM.
 * Khóa = id phiên WebSocket = simpSessionId của STOMP.
 */
@Slf4j
public class ChatSessionRegistry {

    /** Mã đóng riêng của app (4000–4999), FE dựa vào để biết nên làm mới token rồi kết nối lại hay thôi. */
    public static final CloseStatus TOKEN_EXPIRED = new CloseStatus(4001, "TOKEN_EXPIRED");
    public static final CloseStatus REMOVED = new CloseStatus(4003, "REMOVED_FROM_TRIP");
    public static final CloseStatus LOGGED_OUT = new CloseStatus(4004, "LOGGED_OUT");

    private static final class Entry {
        final WebSocketSession socket;
        volatile Long userId;
        volatile Instant expiresAt;
        final Set<Long> trips = ConcurrentHashMap.newKeySet();

        Entry(WebSocketSession socket) {
            this.socket = socket;
        }
    }

    private final Map<String, Entry> sessions = new ConcurrentHashMap<>();
    private final Clock clock;
    private final int maxConnections;
    private final int maxPerUser;

    public ChatSessionRegistry(Clock clock, int maxConnections, int maxPerUser) {
        this.clock = clock;
        this.maxConnections = maxConnections;
        this.maxPerUser = maxPerUser;
    }

    /** Bọc handler để ghi nhận / gỡ WebSocketSession (đăng ký qua WebSocketTransportRegistration). */
    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                sessions.put(session.getId(), new Entry(session));
                super.afterConnectionEstablished(session);
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
                sessions.remove(session.getId());
                super.afterConnectionClosed(session, status);
            }
        };
    }

    /** Khung CONNECT hợp lệ: gắn người dùng + hạn token, kiểm giới hạn kết nối. */
    public synchronized void authenticate(String sessionId, Long userId, Instant expiresAt) {
        Entry entry = sessions.get(sessionId);
        if (entry == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        long total = sessions.values().stream().filter(e -> e.userId != null).count();
        long mine = sessions.values().stream().filter(e -> userId.equals(e.userId)).count();
        if (total >= maxConnections || mine >= maxPerUser) {
            throw new BusinessException(ErrorCode.CHAT_RATE_LIMITED, "Quá nhiều kết nối chat, thử lại sau");
        }
        entry.userId = userId;
        entry.expiresAt = expiresAt;
    }

    /** userId của phiên đã CONNECT; empty nếu chưa xác thực. Không bao giờ tin header của client. */
    public Optional<Long> userOf(String sessionId) {
        Entry entry = sessionId == null ? null : sessions.get(sessionId);
        return entry == null ? Optional.empty() : Optional.ofNullable(entry.userId);
    }

    public void subscribed(String sessionId, Long tripId) {
        Entry entry = sessions.get(sessionId);
        if (entry != null) {
            entry.trips.add(tripId);
        }
    }

    public boolean isSubscribed(String sessionId, Long tripId) {
        Entry entry = sessions.get(sessionId);
        return entry != null && entry.trips.contains(tripId);
    }

    /** Những người đang mở phòng chat của chuyến này (để khỏi đẩy thông báo cho họ, docs/sdd-pwa-push.md §5.9). */
    public Set<Long> usersSubscribedTo(Long tripId) {
        return sessions.values().stream()
                .filter(e -> e.userId != null && e.trips.contains(tripId))
                .map(e -> e.userId)
                .collect(java.util.stream.Collectors.toSet());
    }

    /** Đóng các phiên có token đã hết hạn (gọi định kỳ). Trả số phiên đã đóng. */
    public int closeExpired() {
        Instant now = clock.instant();
        int closed = 0;
        for (Entry e : sessions.values()) {
            if (e.expiresAt != null && !e.expiresAt.isAfter(now)) {
                close(e, TOKEN_EXPIRED);
                closed++;
            }
        }
        return closed;
    }

    /** Bị loại / tự rời nhóm: đóng mọi phiên của người đó đang nghe chuyến này. */
    public void closeSubscribers(Long userId, Long tripId) {
        sessions.values().stream()
                .filter(e -> userId.equals(e.userId) && e.trips.contains(tripId))
                .forEach(e -> close(e, REMOVED));
    }

    /** Đăng xuất mọi thiết bị: đóng mọi phiên của người đó. */
    public void closeAllOf(Long userId) {
        sessions.values().stream().filter(e -> userId.equals(e.userId)).forEach(e -> close(e, LOGGED_OUT));
    }

    public int size() {
        return sessions.size();
    }

    private static void close(Entry entry, CloseStatus status) {
        try {
            if (entry.socket.isOpen()) {
                entry.socket.close(status);
            }
        } catch (IOException | RuntimeException e) {
            log.debug("Đóng phiên chat {} lỗi: {}", entry.socket.getId(), e.getMessage());
        }
    }
}
