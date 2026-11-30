package com.tripplanner.chat.link;

import com.tripplanner.chat.dto.ChatDtos.LinkPreviewResponse;
import com.tripplanner.config.AppProperties;
import com.tripplanner.media.StorageService;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Xem trước link trong chat (docs/sdd-trip-chat.md 5.2). Gắn vào tin trong transaction gửi/sửa; tải bất đồng bộ SAU
 * COMMIT trên executor riêng tối đa 2 luồng (hàng đợi 20, đầy thì bỏ: dòng PENDING tự thành FAILED sau 2 phút); mỗi
 * người tối đa 10 lần kích hoạt tải / phút. Tải xong phát {@link LinkPreviewReady} để chat phát sự kiện PREVIEW.
 */
@Slf4j
@Service
public class LinkPreviewService {

    static final Duration OK_TTL = Duration.ofDays(7);
    static final Duration FAIL_TTL = Duration.ofHours(1);
    static final Duration PENDING_TTL = Duration.ofMinutes(2);
    static final int FETCH_PER_MINUTE = 10;
    private static final int MAX_TRACKED_USERS = 1000;

    /** Tải xong (OK / EMPTY / FAILED) một URL. */
    public record LinkPreviewReady(String urlHash) {
    }

    private final LinkPreviewRepository repository;
    private final LinkPreviewSource source;
    private final StorageService storage;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final boolean enabled;
    private final ThreadPoolExecutor executor;
    private final Map<Long, Deque<Instant>> userFetches = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Deque<Instant>> eldest) {
            return size() > MAX_TRACKED_USERS;
        }
    };

    public LinkPreviewService(LinkPreviewRepository repository, LinkPreviewSource source, StorageService storage,
                              ApplicationEventPublisher events, PlatformTransactionManager txManager,
                              AppProperties properties, Clock clock) {
        this.repository = repository;
        this.source = source;
        this.storage = storage;
        this.events = events;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
        this.enabled = properties.chat() == null || properties.chat().linkPreviewEnabled();
        AtomicInteger n = new AtomicInteger();
        this.executor = new ThreadPoolExecutor(2, 2, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(20), r -> {
            Thread t = new Thread(r, "link-preview-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        }, new ThreadPoolExecutor.DiscardPolicy());
        this.executor.allowCoreThreadTimeOut(true);
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    /**
     * Gọi TRONG transaction gửi / sửa tin: trả url_hash để gắn vào tin (rỗng nếu tin không có link). Dòng
     * link_previews luôn tồn tại sau lệnh này (FK). Nếu dòng hết hạn và người gửi còn lượt, giành quyền tải và hẹn tải
     * sau commit.
     */
    public Optional<String> attach(String body, Long userId) {
        Optional<String> url = LinkExtractor.firstUrl(body);
        if (url.isEmpty()) {
            return Optional.empty();
        }
        String hash = LinkExtractor.hash(url.get());
        repository.insertIfAbsent(hash, url.get());
        Instant now = clock.instant();
        if (enabled && repository.countExpired(hash, now.minus(OK_TTL), now.minus(FAIL_TTL),
                now.minus(PENDING_TTL)) > 0 && tryAcquire(userId)) {
            int claimed = repository.claim(hash, now, now.minus(OK_TTL), now.minus(FAIL_TTL),
                    now.minus(PENDING_TTL));
            if (claimed == 1) {
                scheduleAfterCommit(hash, url.get());
            }
        }
        return Optional.of(hash);
    }

    static boolean expired(LinkPreview p, Instant now) {
        Duration ttl = switch (p.getStatus()) {
            case LinkPreview.OK -> OK_TTL;
            case LinkPreview.PENDING -> PENDING_TTL;
            default -> FAIL_TTL;
        };
        return !p.getFetchedAt().plus(ttl).isAfter(now);
    }

    public Map<String, LinkPreview> load(Collection<String> hashes) {
        if (hashes.isEmpty()) {
            return Map.of();
        }
        return repository.findAllById(hashes.stream().distinct().toList()).stream()
                .collect(Collectors.toMap(LinkPreview::getUrlHash, Function.identity()));
    }

    /** PENDING quá 2 phút (server khởi động lại / hàng đợi đầy) trả là FAILED để FE không kẹt ở khung xương. */
    public LinkPreviewResponse toResponse(LinkPreview p) {
        if (p == null) {
            return null;
        }
        String status = p.getStatus();
        if (LinkPreview.PENDING.equals(status) && expired(p, clock.instant())) {
            status = LinkPreview.FAILED;
        }
        boolean ok = LinkPreview.OK.equals(status);
        String image = !ok ? null
                : p.getImageUrl() != null ? p.getImageUrl()
                : p.getImageKey() != null ? storage.publicUrl(p.getImageKey()) : null;
        return new LinkPreviewResponse(p.getUrl(), status,
                ok ? p.getSiteName() : null, ok ? p.getTitle() : null, ok ? p.getDescription() : null, image);
    }

    // ---------------------------------------------------------------- tải

    private void scheduleAfterCommit(String hash, String url) {
        Runnable submit = () -> executor.execute(() -> run(hash, url));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    submit.run();
                }
            });
        } else {
            submit.run();
        }
    }

    void run(String hash, String url) {
        String status;
        LinkPreviewSource.Fetched fetched = null;
        String imageKey = null;
        try {
            fetched = source.fetch(url);
            if (fetched == null || fetched.isEmpty()) {
                status = LinkPreview.EMPTY;
            } else {
                status = LinkPreview.OK;
                if (fetched.image() != null && fetched.imageType() != null && fetched.directImageUrl() == null) {
                    try {
                        imageKey = "link-thumb/" + hash + "." + fetched.imageType().getExtension();
                        storage.put(imageKey, fetched.image(), fetched.imageType().getContentType());
                    } catch (RuntimeException e) {
                        imageKey = null;
                        log.warn("Lưu thumbnail link lỗi: {}", e.getMessage());
                    }
                }
            }
        } catch (Exception e) {
            // Không log URL (có thể chứa thông tin riêng trong query)
            log.debug("Tải xem trước link lỗi: {}", e.getMessage());
            status = LinkPreview.FAILED;
        }
        String finalStatus = status;
        LinkPreviewSource.Fetched f = fetched;
        String key = imageKey;
        try {
            tx.executeWithoutResult(s -> repository.findById(hash).ifPresent(p -> {
                p.setStatus(finalStatus);
                p.setFetchedAt(clock.instant());
                boolean ok = LinkPreview.OK.equals(finalStatus);
                p.setSiteName(ok ? f.siteName() : null);
                p.setTitle(ok ? f.title() : null);
                p.setDescription(ok ? f.description() : null);
                p.setImageUrl(ok ? f.directImageUrl() : null);
                p.setImageKey(ok && f.directImageUrl() == null ? key : null);
            }));
            events.publishEvent(new LinkPreviewReady(hash));
        } catch (RuntimeException e) {
            log.warn("Lưu xem trước link lỗi: {}", e.getMessage());
        }
    }

    private synchronized boolean tryAcquire(Long userId) {
        Instant now = clock.instant();
        Deque<Instant> q = userFetches.computeIfAbsent(userId, k -> new ArrayDeque<>());
        while (!q.isEmpty() && !q.peekFirst().plus(Duration.ofMinutes(1)).isAfter(now)) {
            q.pollFirst();
        }
        if (q.size() >= FETCH_PER_MINUTE) {
            return false;
        }
        q.addLast(now);
        return true;
    }

}
