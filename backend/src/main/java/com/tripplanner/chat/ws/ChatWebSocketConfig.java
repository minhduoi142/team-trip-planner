package com.tripplanner.chat.ws;

import com.tripplanner.config.AppProperties;
import com.tripplanner.trip.TripAccessService;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

/**
 * WebSocket của chat (docs/sdd-trip-chat.md 3.1): STOMP + broker trong bộ nhớ (chỉ đúng với 1 instance backend),
 * endpoint {@code /ws/chat} (không SockJS). Origin được kiểm lúc bắt tay theo {@code CORS_ALLOWED_ORIGINS}.
 * Giới hạn khung / bộ đệm để giữ RAM. {@code CHAT_ENABLED=false} tắt WebSocket; REST chat vẫn chạy (FE tự hỏi định kỳ).
 */
@Configuration
@EnableWebSocketMessageBroker
@ConditionalOnProperty(prefix = "app.chat", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ChatWebSocketConfig implements WebSocketMessageBrokerConfigurer {

    static final int MAX_FRAME_BYTES = 8 * 1024;
    static final int SEND_BUFFER_BYTES = 512 * 1024;
    static final int SEND_TIME_LIMIT_MS = 10_000;
    static final long HEARTBEAT_MS = 25_000;

    private final AppProperties properties;
    private final ChatSessionRegistry registry;
    private final ChatChannelInterceptor interceptor;
    /** Lịch heartbeat riêng, KHÔNG là bean: tránh tranh chỗ TaskScheduler mặc định của @Scheduled. */
    private final ThreadPoolTaskScheduler heartbeat = new ThreadPoolTaskScheduler();

    public ChatWebSocketConfig(AppProperties properties, ChatSessionRegistry registry,
                               ChatChannelInterceptor interceptor) {
        this.properties = properties;
        this.registry = registry;
        this.interceptor = interceptor;
        heartbeat.setPoolSize(1);
        heartbeat.setThreadNamePrefix("chat-heartbeat-");
        heartbeat.initialize();
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry endpoints) {
        endpoints.addEndpoint("/ws/chat")
                .setAllowedOrigins(properties.cors().allowedOrigins().toArray(String[]::new));
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry broker) {
        broker.enableSimpleBroker("/topic")
                .setHeartbeatValue(new long[] {HEARTBEAT_MS, HEARTBEAT_MS})
                .setTaskScheduler(heartbeat);
        broker.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(interceptor);
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration transport) {
        transport.setMessageSizeLimit(MAX_FRAME_BYTES)
                .setSendBufferSizeLimit(SEND_BUFFER_BYTES)
                .setSendTimeLimit(SEND_TIME_LIMIT_MS)
                .addDecoratorFactory(registry::decorate);
    }

    @PreDestroy
    void shutdown() {
        heartbeat.shutdown();
    }

    /** Bean riêng để dùng được ở listener / job kể cả khi tách cấu hình. */
    @Configuration
    @ConditionalOnProperty(prefix = "app.chat", name = "enabled", havingValue = "true", matchIfMissing = true)
    static class Beans {

        @Bean
        ChatSessionRegistry chatSessionRegistry(Clock clock, AppProperties properties) {
            AppProperties.Chat chat = properties.chat();
            return new ChatSessionRegistry(clock, chat == null ? 300 : chat.maxConnections(),
                    chat == null ? 5 : chat.maxConnectionsPerUser());
        }

        @Bean
        ChatChannelInterceptor chatChannelInterceptor(JwtDecoder jwtDecoder, TripAccessService accessService,
                                                      ChatSessionRegistry registry) {
            return new ChatChannelInterceptor(jwtDecoder, accessService, registry);
        }
    }
}
