package com.tripplanner.ai;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Giới hạn lượt gọi AI trong bộ nhớ (docs/sdd-chat-summary.md 5.7): mỗi người {@code userPerHour} lượt / 60 phút,
 * mỗi chuyến {@code tripPerDay} lượt / 24 giờ (cửa sổ trượt), toàn hệ thống {@code dailyLimit} lượt / ngày (theo ngày
 * của {@link Clock}, Asia/Ho_Chi_Minh). Chỉ ghi nhận khi cả 3 đều còn lượt. Khởi động lại thì về 0 (chấp nhận được:
 * quota thật nằm ở nhà cung cấp, vượt thì họ chỉ trả 429).
 */
public class AiUsageLimiter {

    public enum Result { OK, USER_LIMIT, TRIP_LIMIT, DAILY_LIMIT }

    static final Duration USER_WINDOW = Duration.ofHours(1);
    static final Duration TRIP_WINDOW = Duration.ofHours(24);
    static final int MAX_KEYS = 2_000;

    private final Clock clock;
    private final int userPerHour;
    private final int tripPerDay;
    private final int dailyLimit;
    private final Map<Long, Deque<Instant>> byUser = lru();
    private final Map<Long, Deque<Instant>> byTrip = lru();
    private LocalDate day;
    private int usedToday;

    public AiUsageLimiter(Clock clock, int userPerHour, int tripPerDay, int dailyLimit) {
        this.clock = clock;
        this.userPerHour = userPerHour;
        this.tripPerDay = tripPerDay;
        this.dailyLimit = dailyLimit;
    }

    public synchronized Result tryAcquire(Long userId, Long tripId) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.now(clock);
        if (!today.equals(day)) {
            day = today;
            usedToday = 0;
        }
        if (usedToday >= dailyLimit) {
            return Result.DAILY_LIMIT;
        }
        Deque<Instant> user = window(byUser, userId, now.minus(USER_WINDOW));
        if (user.size() >= userPerHour) {
            return Result.USER_LIMIT;
        }
        Deque<Instant> trip = window(byTrip, tripId, now.minus(TRIP_WINDOW));
        if (trip.size() >= tripPerDay) {
            return Result.TRIP_LIMIT;
        }
        user.addLast(now);
        trip.addLast(now);
        usedToday++;
        return Result.OK;
    }

    private static Deque<Instant> window(Map<Long, Deque<Instant>> map, Long key, Instant from) {
        Deque<Instant> times = map.computeIfAbsent(key, k -> new ArrayDeque<>());
        while (!times.isEmpty() && !times.peekFirst().isAfter(from)) {
            times.pollFirst();
        }
        return times;
    }

    private static Map<Long, Deque<Instant>> lru() {
        return new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, Deque<Instant>> eldest) {
                return size() > MAX_KEYS;
            }
        };
    }
}
