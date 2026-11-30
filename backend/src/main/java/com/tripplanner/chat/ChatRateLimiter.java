package com.tripplanner.chat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Giới hạn tần suất gửi tin theo người (docs/sdd-trip-chat.md 4.2), đếm trong bộ nhớ: tối đa {@link #BURST} tin trong
 * {@link #BURST_WINDOW} và {@link #SUSTAINED} tin trong {@link #SUSTAINED_WINDOW}. Chỉ giữ {@link #MAX_USERS} người gần
 * nhất (LRU) và chỉ giữ mốc thời gian trong cửa sổ dài, nên bộ nhớ có giới hạn cứng.
 */
public class ChatRateLimiter {

    static final int BURST = 10;
    static final Duration BURST_WINDOW = Duration.ofSeconds(10);
    static final int SUSTAINED = 60;
    static final Duration SUSTAINED_WINDOW = Duration.ofMinutes(5);
    static final int MAX_USERS = 1_000;

    private final Clock clock;
    private final Map<Long, Deque<Instant>> sent = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Deque<Instant>> eldest) {
            return size() > MAX_USERS;
        }
    };

    public ChatRateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** true = cho gửi (và ghi nhận lượt này); false = vượt giới hạn, không ghi nhận. */
    public synchronized boolean tryAcquire(Long userId) {
        Instant now = clock.instant();
        Deque<Instant> times = sent.computeIfAbsent(userId, id -> new ArrayDeque<>());
        Instant sustainedFrom = now.minus(SUSTAINED_WINDOW);
        while (!times.isEmpty() && !times.peekFirst().isAfter(sustainedFrom)) {
            times.pollFirst();
        }
        if (times.size() >= SUSTAINED) {
            return false;
        }
        Instant burstFrom = now.minus(BURST_WINDOW);
        long recent = times.stream().filter(t -> t.isAfter(burstFrom)).count();
        if (recent >= BURST) {
            return false;
        }
        times.addLast(now);
        return true;
    }

    synchronized int trackedUsers() {
        return sent.size();
    }
}
