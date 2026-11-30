package com.tripplanner.ai;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import lombok.extern.slf4j.Slf4j;

/**
 * Thử lần lượt các nhà cung cấp (docs/sdd-chat-summary.md 5.2): lỗi tạm thời (429, 5xx, timeout) thì chuyển sang bên
 * kế tiếp; lỗi cấu hình hoặc bị chặn nội dung thì dừng. Bên vừa trả 429 được cho "nghỉ" theo retry-after để các lượt
 * sau đi thẳng bên khác. Tối đa {@code maxConcurrent} lượt gọi cùng lúc; quá thì báo bận ngay, không xếp hàng.
 */
@Slf4j
public class FailoverAiGateway implements AiGateway {

    private final List<? extends AiGateway> providers;
    private final List<String> labels;
    private final Semaphore permits;
    private final Clock clock;
    private final Map<String, Instant> restingUntil = new ConcurrentHashMap<>();

    /** {@code labels.get(i)} là tên của {@code providers.get(i)}. */
    public FailoverAiGateway(List<? extends AiGateway> providers, List<String> labels, int maxConcurrent,
                             Clock clock) {
        if (providers.size() != labels.size()) {
            throw new IllegalArgumentException("providers và labels phải cùng độ dài");
        }
        this.providers = List.copyOf(providers);
        this.labels = List.copyOf(labels);
        this.permits = new Semaphore(Math.max(1, maxConcurrent));
        this.clock = clock;
    }

    @Override
    public AiResult generateJson(AiRequest request) {
        if (!permits.tryAcquire()) {
            throw AiUnavailableException.busy();
        }
        try {
            AiUnavailableException last = null;
            boolean tried = false;
            for (int i = 0; i < providers.size(); i++) {
                String label = labels.get(i);
                Instant until = restingUntil.get(label);
                if (until != null && until.isAfter(clock.instant())) {
                    continue;
                }
                if (tried) {
                    log.warn("AI: chuyển sang nhà cung cấp dự phòng {}", label);
                }
                tried = true;
                try {
                    AiResult result = providers.get(i).generateJson(request);
                    restingUntil.remove(label);
                    return result;
                } catch (AiUnavailableException e) {
                    if (e.getRetryAfterSeconds() != null) {
                        restingUntil.put(label, clock.instant().plusSeconds(e.getRetryAfterSeconds()));
                    }
                    if (!e.isRetryable()) {
                        throw e;
                    }
                    last = e;
                }
            }
            throw last != null ? last : new AiUnavailableException("Mọi nhà cung cấp AI đang tạm hết lượt", true);
        } finally {
            permits.release();
        }
    }
}
