package com.tripplanner.chat.ws;

import com.tripplanner.auth.UserLoggedOutAll;
import com.tripplanner.notification.event.MemberLeft;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Đóng phiên WebSocket khi quyền thay đổi (docs/sdd-trip-chat.md 4.1): token hết hạn (quét mỗi 30 giây), rời / bị loại
 * khỏi nhóm (sau commit), đăng xuất mọi thiết bị.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.chat", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ChatSessionEvents {

    private final ChatSessionRegistry registry;

    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    public void closeExpiredSessions() {
        int closed = registry.closeExpired();
        if (closed > 0) {
            log.debug("Đã đóng {} phiên chat có token hết hạn", closed);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMemberLeft(MemberLeft event) {
        registry.closeSubscribers(event.userId(), event.tripId());
    }

    /** logoutAll không chạy trong transaction nên nghe thường. */
    @EventListener
    public void onLoggedOutAll(UserLoggedOutAll event) {
        registry.closeAllOf(event.userId());
    }
}
