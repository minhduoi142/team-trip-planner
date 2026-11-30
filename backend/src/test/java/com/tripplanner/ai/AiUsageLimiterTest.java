package com.tripplanner.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.tripplanner.ai.AiUsageLimiter.Result;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class AiUsageLimiterTest {

    // 10:00 giờ VN
    private final TestClock clock = new TestClock(Instant.parse("2026-12-01T03:00:00Z"));

    @Test
    void userLimitIsPerHourSlidingWindow() {
        AiUsageLimiter limiter = new AiUsageLimiter(clock, 3, 100, 100);
        assertThat(limiter.tryAcquire(1L, 10L)).isEqualTo(Result.OK);
        assertThat(limiter.tryAcquire(1L, 11L)).isEqualTo(Result.OK);
        assertThat(limiter.tryAcquire(1L, 12L)).isEqualTo(Result.OK);
        assertThat(limiter.tryAcquire(1L, 13L)).isEqualTo(Result.USER_LIMIT);
        assertThat(limiter.tryAcquire(2L, 13L)).isEqualTo(Result.OK);   // người khác vẫn được
        clock.advance(Duration.ofMinutes(61));
        assertThat(limiter.tryAcquire(1L, 13L)).isEqualTo(Result.OK);
    }

    @Test
    void tripLimitCountsEveryMember() {
        AiUsageLimiter limiter = new AiUsageLimiter(clock, 10, 2, 100);
        assertThat(limiter.tryAcquire(1L, 10L)).isEqualTo(Result.OK);
        assertThat(limiter.tryAcquire(2L, 10L)).isEqualTo(Result.OK);
        assertThat(limiter.tryAcquire(3L, 10L)).isEqualTo(Result.TRIP_LIMIT);
        clock.advance(Duration.ofHours(24).plusSeconds(1));
        assertThat(limiter.tryAcquire(3L, 10L)).isEqualTo(Result.OK);
    }

    @Test
    void rejectedCallsAreNotCounted() {
        AiUsageLimiter limiter = new AiUsageLimiter(clock, 1, 1, 100);
        assertThat(limiter.tryAcquire(1L, 10L)).isEqualTo(Result.OK);
        assertThat(limiter.tryAcquire(1L, 11L)).isEqualTo(Result.USER_LIMIT);
        // chuyến 11 chưa bị tính lượt bị từ chối ở trên
        assertThat(limiter.tryAcquire(2L, 11L)).isEqualTo(Result.OK);
    }

    @Test
    void dailyLimitResetsAtMidnightVietnamTime() {
        AiUsageLimiter limiter = new AiUsageLimiter(clock, 10, 10, 2);
        assertThat(limiter.tryAcquire(1L, 10L)).isEqualTo(Result.OK);
        assertThat(limiter.tryAcquire(2L, 11L)).isEqualTo(Result.OK);
        assertThat(limiter.tryAcquire(3L, 12L)).isEqualTo(Result.DAILY_LIMIT);
        clock.advance(Duration.ofHours(13).plusMinutes(59));   // 23:59 VN, vẫn cùng ngày
        assertThat(limiter.tryAcquire(3L, 12L)).isEqualTo(Result.DAILY_LIMIT);
        clock.advance(Duration.ofMinutes(2));                    // 00:01 VN hôm sau
        assertThat(limiter.tryAcquire(3L, 12L)).isEqualTo(Result.OK);
    }
}
