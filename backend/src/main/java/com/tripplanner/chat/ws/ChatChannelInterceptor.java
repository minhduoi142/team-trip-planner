package com.tripplanner.chat.ws;

import com.tripplanner.common.BusinessException;
import com.tripplanner.trip.TripAccessService;
import com.tripplanner.trip.TripRole;
import java.security.Principal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/**
 * Chặn từng khung STOMP từ client (docs/sdd-trip-chat.md 4.1):
 * <ul>
 *   <li>CONNECT: bắt buộc header {@code Authorization: Bearer <access token>}, giải bằng JwtDecoder của app;</li>
 *   <li>SUBSCRIBE: chỉ {@code /topic/trips/{id}/chat}, và phải là thành viên chuyến đó;</li>
 *   <li>SEND: chỉ {@code /app/trips/{id}/typing}, và phải đang nghe chuyến đó. Tin nhắn thật gửi qua REST;</li>
 *   <li>mọi khung khác (trừ DISCONNECT) cần phiên đã xác thực.</li>
 * </ul>
 * Danh tính lấy từ {@link ChatSessionRegistry} theo id phiên, không bao giờ từ header client gửi lên.
 */
@Slf4j
public class ChatChannelInterceptor implements ChannelInterceptor {

    static final Pattern TOPIC = Pattern.compile("^/topic/trips/(\\d{1,18})/chat$");
    static final Pattern TYPING = Pattern.compile("^/app/trips/(\\d{1,18})/typing$");

    private final JwtDecoder jwtDecoder;
    private final TripAccessService accessService;
    private final ChatSessionRegistry registry;

    public ChatChannelInterceptor(JwtDecoder jwtDecoder, TripAccessService accessService,
                                  ChatSessionRegistry registry) {
        this.jwtDecoder = jwtDecoder;
        this.accessService = accessService;
        this.registry = registry;
    }

    /** Principal của phiên chat: tên = userId. */
    public record ChatPrincipal(Long userId) implements Principal {
        @Override
        public String getName() {
            return String.valueOf(userId);
        }
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }
        String sessionId = accessor.getSessionId();
        StompCommand command = accessor.getCommand();
        switch (command) {
            case CONNECT, STOMP -> connect(accessor, sessionId);
            case SUBSCRIBE -> subscribe(accessor, sessionId);
            case SEND -> send(accessor, sessionId);
            case DISCONNECT -> {
                // luôn cho ngắt
            }
            default -> requireUser(sessionId);
        }
        return message;
    }

    private void connect(StompHeaderAccessor accessor, String sessionId) {
        String header = accessor.getFirstNativeHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw reject("Thiếu token");
        }
        Jwt jwt;
        try {
            jwt = jwtDecoder.decode(header.substring(7).trim());
        } catch (JwtException e) {
            throw reject("Token không hợp lệ hoặc đã hết hạn");
        }
        Long userId;
        try {
            userId = Long.valueOf(jwt.getSubject());
        } catch (NumberFormatException e) {
            throw reject("Token không hợp lệ");
        }
        try {
            registry.authenticate(sessionId, userId, jwt.getExpiresAt());
        } catch (BusinessException e) {
            throw reject(e.getMessage());
        }
        accessor.setUser(new ChatPrincipal(userId));
    }

    private void subscribe(StompHeaderAccessor accessor, String sessionId) {
        Long userId = requireUser(sessionId);
        Matcher m = TOPIC.matcher(String.valueOf(accessor.getDestination()));
        if (!m.matches()) {
            throw reject("Kênh không hợp lệ");
        }
        Long tripId = Long.valueOf(m.group(1));
        try {
            accessService.require(tripId, userId, TripRole.VIEWER);
        } catch (BusinessException e) {
            throw reject("Bạn không thuộc chuyến này");
        }
        registry.subscribed(sessionId, tripId);
    }

    private void send(StompHeaderAccessor accessor, String sessionId) {
        requireUser(sessionId);
        Matcher m = TYPING.matcher(String.valueOf(accessor.getDestination()));
        if (!m.matches() || !registry.isSubscribed(sessionId, Long.valueOf(m.group(1)))) {
            throw reject("Không được gửi tới kênh này");
        }
    }

    private Long requireUser(String sessionId) {
        return registry.userOf(sessionId).orElseThrow(() -> reject("Chưa xác thực"));
    }

    private static MessageDeliveryException reject(String reason) {
        return new MessageDeliveryException(reason);
    }
}
