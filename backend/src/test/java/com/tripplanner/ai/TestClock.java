package com.tripplanner.ai;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

/** Đồng hồ chỉnh được cho test (múi giờ Asia/Ho_Chi_Minh như ứng dụng). */
public final class TestClock extends Clock {

    public static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private Instant now;

    public TestClock(Instant start) {
        this.now = start;
    }

    public void advance(Duration duration) {
        now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
        return VN;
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
