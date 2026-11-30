package com.tripplanner.chat;

import com.tripplanner.chat.dto.ChatDtos.ChatEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Phát sự kiện chat tới {@code /topic/trips/{tripId}/chat}. Gọi trong transaction thì chỉ phát SAU KHI COMMIT
 * (rollback thì không ai nhận được tin ma). Lỗi phát chỉ ghi log: tin đã lưu DB, client sẽ bù bằng REST ?after=.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatBroadcaster {

    /** Không có khi CHAT_ENABLED=false (WebSocket tắt): khi đó không phát gì, FE tự hỏi định kỳ. */
    private final ObjectProvider<SimpMessagingTemplate> messaging;

    public static String topic(Long tripId) {
        return "/topic/trips/" + tripId + "/chat";
    }

    public void publishAfterCommit(Long tripId, ChatEvent event) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send(tripId, event);
                }
            });
        } else {
            send(tripId, event);
        }
    }

    private void send(Long tripId, ChatEvent event) {
        SimpMessagingTemplate template = messaging.getIfAvailable();
        if (template == null) {
            return;
        }
        try {
            template.convertAndSend(topic(tripId), event);
        } catch (RuntimeException e) {
            log.warn("Không phát được sự kiện chat {} của chuyến {}: {}", event.type(), tripId, e.getMessage());
        }
    }
}
