package com.tripplanner.chat.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.tripplanner.common.BusinessException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

class ChatSessionRegistryTest {

    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private static WebSocketSession socket(String id) {
        WebSocketSession s = mock(WebSocketSession.class);
        given(s.getId()).willReturn(id);
        given(s.isOpen()).willReturn(true);
        return s;
    }

    private static void open(WebSocketHandler handler, WebSocketSession s) throws Exception {
        handler.afterConnectionEstablished(s);
    }

    @Test
    void closesOnlySessionsWhoseTokenExpired() throws Exception {
        ChatSessionRegistry registry = new ChatSessionRegistry(clock, 300, 5);
        WebSocketHandler handler = registry.decorate(mock(WebSocketHandler.class));
        WebSocketSession expired = socket("a");
        WebSocketSession valid = socket("b");
        open(handler, expired);
        open(handler, valid);
        registry.authenticate("a", 1L, NOW.minusSeconds(1));
        registry.authenticate("b", 2L, NOW.plusSeconds(600));

        assertThat(registry.closeExpired()).isEqualTo(1);
        verify(expired).close(ChatSessionRegistry.TOKEN_EXPIRED);
        verify(valid, never()).close(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void enforcesConnectionLimits() throws Exception {
        ChatSessionRegistry registry = new ChatSessionRegistry(clock, 3, 2);
        WebSocketHandler handler = registry.decorate(mock(WebSocketHandler.class));
        for (String id : new String[] {"a", "b", "c", "d"}) {
            open(handler, socket(id));
        }
        registry.authenticate("a", 1L, NOW.plusSeconds(600));
        registry.authenticate("b", 1L, NOW.plusSeconds(600));
        assertThatThrownBy(() -> registry.authenticate("c", 1L, NOW.plusSeconds(600)))
                .isInstanceOf(BusinessException.class);   // quá 2 kết nối / người
        registry.authenticate("c", 2L, NOW.plusSeconds(600));
        assertThatThrownBy(() -> registry.authenticate("d", 3L, NOW.plusSeconds(600)))
                .isInstanceOf(BusinessException.class);   // quá 3 kết nối toàn server
        // Phiên chưa bắt tay WebSocket thì không xác thực được
        assertThatThrownBy(() -> registry.authenticate("zzz", 9L, NOW.plusSeconds(600)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void closesSubscribersOfTripAndAllSessionsOnLogout() throws Exception {
        ChatSessionRegistry registry = new ChatSessionRegistry(clock, 300, 5);
        WebSocketHandler handler = registry.decorate(mock(WebSocketHandler.class));
        WebSocketSession tripA = socket("a");
        WebSocketSession tripB = socket("b");
        open(handler, tripA);
        open(handler, tripB);
        registry.authenticate("a", 7L, NOW.plusSeconds(600));
        registry.authenticate("b", 7L, NOW.plusSeconds(600));
        registry.subscribed("a", 100L);
        registry.subscribed("b", 200L);

        registry.closeSubscribers(7L, 100L);
        verify(tripA).close(ChatSessionRegistry.REMOVED);
        verify(tripB, never()).close(ChatSessionRegistry.REMOVED);

        registry.closeAllOf(7L);
        verify(tripB).close(ChatSessionRegistry.LOGGED_OUT);
        assertThat(registry.userOf("a")).contains(7L);
        assertThat(registry.userOf("nope")).isEmpty();
    }
}
