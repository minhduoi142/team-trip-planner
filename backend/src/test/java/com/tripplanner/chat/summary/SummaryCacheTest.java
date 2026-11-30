package com.tripplanner.chat.summary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tripplanner.ai.TestClock;
import com.tripplanner.chat.summary.dto.ChatSummaryDtos.ChatSummaryResponse;
import com.tripplanner.chat.summary.dto.ChatSummaryDtos.ChatSummaryScope;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SummaryCacheTest {

    private final TestClock clock = new TestClock(Instant.parse("2026-12-01T03:00:00Z"));
    private final SummaryCache cache = new SummaryCache(clock, Duration.ofMinutes(60), 2);

    private static ChatSummaryResponse response(String overview) {
        return new ChatSummaryResponse(overview, List.of(), List.of(), List.of(), List.of(), ChatSummaryScope.UNREAD,
                1, 2, 2, false, false, Instant.EPOCH, "Groq");
    }

    @Test
    void cachesForTtlAndMarksHits() {
        AtomicInteger calls = new AtomicInteger();
        String key = SummaryCache.key(1, 10, 20);
        assertThat(cache.get(1, key, () -> response("a" + calls.incrementAndGet())).cached()).isFalse();
        ChatSummaryResponse hit = cache.get(1, key, () -> response("a" + calls.incrementAndGet()));
        assertThat(hit.cached()).isTrue();
        assertThat(hit.overview()).isEqualTo("a1");
        clock.advance(Duration.ofMinutes(61));
        assertThat(cache.get(1, key, () -> response("a" + calls.incrementAndGet())).overview()).isEqualTo("a2");
    }

    @Test
    void errorsAreNotCached() {
        String key = SummaryCache.key(1, 10, 20);
        assertThatThrownBy(() -> cache.get(1, key, () -> {
            throw new IllegalStateException("lỗi");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(cache.get(1, key, () -> response("ok")).cached()).isFalse();
    }

    @Test
    void invalidateTripRemovesOnlyThatTrip() {
        cache.get(1, SummaryCache.key(1, 10, 20), () -> response("t1"));
        cache.get(2, SummaryCache.key(2, 10, 20), () -> response("t2"));
        cache.invalidateTrip(1);
        assertThat(cache.get(1, SummaryCache.key(1, 10, 20), () -> response("t1-new")).cached()).isFalse();
        assertThat(cache.get(2, SummaryCache.key(2, 10, 20), () -> response("x")).cached()).isTrue();
    }

    @Test
    void lruLimit() {
        cache.get(1, SummaryCache.key(1, 1, 1), () -> response("a"));
        cache.get(1, SummaryCache.key(1, 2, 2), () -> response("b"));
        cache.get(1, SummaryCache.key(1, 3, 3), () -> response("c"));
        assertThat(cache.size()).isEqualTo(2);
    }

    @Test
    void resultStartedBeforeInvalidationIsNotStored() {
        String key = SummaryCache.key(1, 10, 20);
        cache.get(1, key, () -> {
            cache.invalidateTrip(1);   // tin bị xóa trong lúc AI đang tóm
            return response("cũ");
        });
        assertThat(cache.get(1, key, () -> response("mới")).overview()).isEqualTo("mới");
    }

    @Test
    void singleFlightSharesOneCall() throws Exception {
        String key = SummaryCache.key(1, 10, 20);
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<ChatSummaryResponse> owner = pool.submit(() -> cache.get(1, key, () -> {
                calls.incrementAndGet();
                entered.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return response("chung");
            }));
            entered.await();
            Future<ChatSummaryResponse> waiter = pool.submit(() -> cache.get(1, key, () -> {
                calls.incrementAndGet();
                return response("riêng");
            }));
            Thread.sleep(100);
            release.countDown();
            assertThat(owner.get().overview()).isEqualTo("chung");
            assertThat(waiter.get().overview()).isEqualTo("chung");
            assertThat(calls.get()).isEqualTo(1);
        }
    }
}
