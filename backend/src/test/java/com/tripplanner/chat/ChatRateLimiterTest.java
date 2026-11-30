package com.tripplanner.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class ChatRateLimiterTest {

    /** Đồng hồ chỉnh tay được. */
    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-01T00:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void burstOfTenPerTenSeconds() {
        MutableClock clock = new MutableClock();
        ChatRateLimiter limiter = new ChatRateLimiter(clock);
        for (int i = 0; i < ChatRateLimiter.BURST; i++) {
            assertThat(limiter.tryAcquire(1L)).isTrue();
        }
        assertThat(limiter.tryAcquire(1L)).isFalse();
        assertThat(limiter.tryAcquire(2L)).isTrue();   // người khác không bị ảnh hưởng

        clock.advance(Duration.ofSeconds(10));
        assertThat(limiter.tryAcquire(1L)).isTrue();   // hết cửa sổ ngắn
    }

    @Test
    void sixtyPerFiveMinutes() {
        MutableClock clock = new MutableClock();
        ChatRateLimiter limiter = new ChatRateLimiter(clock);
        int sent = 0;
        // Gửi đều 1 tin mỗi 2 giây: không chạm giới hạn ngắn, chỉ chạm giới hạn 5 phút
        for (int i = 0; i < 100; i++) {
            if (limiter.tryAcquire(1L)) {
                sent++;
            }
            clock.advance(Duration.ofSeconds(2));
        }
        // 100 lượt trong 200 giây (< 5 phút) → chỉ 60 lượt được nhận
        assertThat(sent).isEqualTo(ChatRateLimiter.SUSTAINED);

        clock.advance(Duration.ofMinutes(5));
        assertThat(limiter.tryAcquire(1L)).isTrue();
    }

    @Test
    void memoryIsBounded() {
        ChatRateLimiter limiter = new ChatRateLimiter(new MutableClock());
        for (long user = 0; user < ChatRateLimiter.MAX_USERS + 500; user++) {
            limiter.tryAcquire(user);
        }
        assertThat(limiter.trackedUsers()).isEqualTo(ChatRateLimiter.MAX_USERS);
    }
}
