package com.tripplanner.chat.summary;

import com.tripplanner.chat.summary.dto.ChatSummaryDtos.ChatSummaryResponse;
import com.tripplanner.config.AppProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Cache bản tóm tắt trong bộ nhớ (docs/sdd-chat-summary.md 5.6), không lưu DB. Khóa {@code tripId:fromId:toId}, dùng
 * chung cho mọi thành viên (quyền đã kiểm trước khi tra cache).
 * <ul>
 *   <li>TTL + LRU giới hạn số mục;</li>
 *   <li>single-flight: nhiều người tóm cùng đoạn cùng lúc → chỉ 1 lượt gọi AI, người chờ không tốn lượt;</li>
 *   <li>thế hệ theo chuyến: sửa/xóa tin hoặc tắt AI → tăng thế hệ + xóa mục của chuyến. Lượt gọi AI bắt đầu trước
 *       khi thế hệ đổi thì KHÔNG được ghi cache (tin vừa xóa không lọt vào bản tóm tắt dùng lại);</li>
 *   <li>lỗi không cache.</li>
 * </ul>
 */
@Component
public class SummaryCache {

    private record Entry(ChatSummaryResponse value, Instant storedAt) {
    }

    private final Clock clock;
    private final Duration ttl;
    private final Map<String, Entry> entries;
    private final ConcurrentHashMap<String, CompletableFuture<ChatSummaryResponse>> inflight = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, AtomicLong> generations = new ConcurrentHashMap<>();

    @Autowired
    public SummaryCache(AppProperties properties, Clock clock) {
        this(clock, Duration.ofMinutes(properties.ai() == null ? 60 : properties.ai().summary().cacheTtlMinutes()),
                properties.ai() == null ? 200 : properties.ai().summary().cacheMaxEntries());
    }

    SummaryCache(Clock clock, Duration ttl, int maxEntries) {
        this.clock = clock;
        this.ttl = ttl;
        this.entries = new LinkedHashMap<>(32, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
                return size() > maxEntries;
            }
        };
    }

    static String key(long tripId, long fromId, long toId) {
        return tripId + ":" + fromId + ":" + toId;
    }

    /**
     * Trả bản trong cache (cached = true) hoặc gọi {@code loader} (cached = false). Người chờ single-flight nhận
     * kết quả của lượt đang chạy (cached = true) hoặc lỗi của lượt đó.
     */
    public ChatSummaryResponse get(long tripId, String key, Supplier<ChatSummaryResponse> loader) {
        ChatSummaryResponse hit = fresh(key);
        if (hit != null) {
            return hit.withMeta(hit.scope(), true);
        }
        CompletableFuture<ChatSummaryResponse> mine = new CompletableFuture<>();
        CompletableFuture<ChatSummaryResponse> running = inflight.putIfAbsent(key, mine);
        if (running != null) {
            try {
                ChatSummaryResponse shared = running.join();
                return shared.withMeta(shared.scope(), true);
            } catch (CompletionException e) {
                throw e.getCause() instanceof RuntimeException r ? r : e;
            }
        }
        try {
            long generation = generation(tripId).get();
            ChatSummaryResponse value = loader.get();
            synchronized (this) {
                if (generation(tripId).get() == generation) {
                    entries.put(key, new Entry(value, clock.instant()));
                }
            }
            mine.complete(value);
            return value;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inflight.remove(key, mine);
        }
    }

    /** Xóa mọi bản tóm tắt của chuyến ngay (vd khi tắt AI). */
    public void invalidateTrip(long tripId) {
        synchronized (this) {
            generation(tripId).incrementAndGet();
            String prefix = tripId + ":";
            entries.keySet().removeIf(k -> k.startsWith(prefix));
        }
    }

    /** Như {@link #invalidateTrip} nhưng chạy sau commit nếu đang trong transaction (sửa/xóa tin). */
    public void invalidateTripAfterCommit(long tripId) {
        // Tăng thế hệ ngay: lượt gọi AI đang chạy (có thể đã đọc nội dung cũ) sẽ không được ghi cache
        invalidateTrip(tripId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    invalidateTrip(tripId);
                }
            });
        }
    }

    private synchronized ChatSummaryResponse fresh(String key) {
        Entry entry = entries.get(key);
        if (entry == null) {
            return null;
        }
        if (!entry.storedAt().plus(ttl).isAfter(clock.instant())) {
            entries.remove(key);
            return null;
        }
        return entry.value();
    }

    private AtomicLong generation(long tripId) {
        return generations.computeIfAbsent(tripId, id -> new AtomicLong());
    }

    synchronized int size() {
        return entries.size();
    }
}
