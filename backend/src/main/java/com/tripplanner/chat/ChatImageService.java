package com.tripplanner.chat;

import com.tripplanner.chat.dto.ChatDtos.ChatImageUploadResponse;
import com.tripplanner.common.BusinessException;
import com.tripplanner.common.ErrorCode;
import com.tripplanner.media.ImageType;
import com.tripplanner.media.StorageService;
import com.tripplanner.media.StorageService.ObjectInfo;
import com.tripplanner.media.StorageService.StoredObject;
import com.tripplanner.trip.TripAccessService;
import com.tripplanner.trip.TripRole;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

/**
 * Ảnh trong chat (docs/sdd-trip-chat.md 5.1): lưu ở bucket RIÊNG TƯ dưới {@code chat/{tripId}/}, không bao giờ có URL
 * công khai; chỉ thành viên chuyến xem được qua {@code GET /messages/{id}/images/{index}}. Key do server sinh và mang
 * kèm kích thước ({@code {uuid}_{w}x{h}.{ext}}) để lúc gửi tin không phải đọc lại ảnh.
 */
@Slf4j
@Service
public class ChatImageService {

    static final long MAX_BYTES = 10L * 1024 * 1024;
    static final int MAX_IMAGES = 4;
    static final Duration ORPHAN_AGE = Duration.ofHours(24);
    static final String PREFIX = "chat/";
    private static final Pattern KEY = Pattern.compile(
            "^chat/(\\d{1,18})/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
                    + "(?:_(\\d{1,5})x(\\d{1,5}))?\\.(jpg|png|webp)$");

    private final TripAccessService accessService;
    private final TripMessageRepository messageRepository;
    private final StorageService storage;
    private final Clock clock;
    /** Tải ảnh lên cũng tốn kho: dùng chung ngưỡng 10 / 10 giây, 60 / 5 phút. */
    private final ChatRateLimiter uploadLimiter;

    public ChatImageService(TripAccessService accessService, TripMessageRepository messageRepository,
                            StorageService storage, Clock clock) {
        this.accessService = accessService;
        this.messageRepository = messageRepository;
        this.storage = storage;
        this.clock = clock;
        this.uploadLimiter = new ChatRateLimiter(clock);
    }

    public ChatImageUploadResponse upload(Long tripId, Long userId, MultipartFile file) {
        accessService.require(tripId, userId, TripRole.VIEWER);
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Chưa chọn ảnh");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new BusinessException(ErrorCode.FILE_TOO_LARGE);
        }
        if (!uploadLimiter.tryAcquire(userId)) {
            throw new BusinessException(ErrorCode.CHAT_RATE_LIMITED);
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không đọc được ảnh");
        }
        ImageType type = ImageType.detect(bytes).orElseThrow(() -> new BusinessException(ErrorCode.UNSUPPORTED_MEDIA_TYPE));
        ImageDimensions.Size size = ImageDimensions.of(bytes, type).orElse(null);
        String key = PREFIX + tripId + "/" + UUID.randomUUID()
                + (size == null ? "" : "_" + size.width() + "x" + size.height()) + "." + type.getExtension();
        storage.putPrivate(key, bytes, type.getContentType());
        return new ChatImageUploadResponse(key, size == null ? null : size.width(), size == null ? null : size.height());
    }

    /**
     * Kiểm các key gửi kèm tin: đúng định dạng do server sinh, đúng chuyến, chưa gắn vào tin nào, object có thật.
     * Key lạ / của chuyến khác / đã dùng → 400 (không nói rõ lý do để không dò được key của người khác).
     */
    List<ChatImage> resolve(Long tripId, List<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return List.of();
        }
        Set<String> distinct = new LinkedHashSet<>(keys);
        if (distinct.size() != keys.size() || distinct.size() > MAX_IMAGES) {
            throw invalid();
        }
        List<ChatImage> out = new ArrayList<>();
        for (String key : distinct) {
            Matcher m = KEY.matcher(key);
            if (!m.matches() || !m.group(1).equals(String.valueOf(tripId))) {
                throw invalid();
            }
            Integer w = m.group(2) == null ? null : Integer.valueOf(m.group(2));
            Integer h = m.group(3) == null ? null : Integer.valueOf(m.group(3));
            String type = switch (m.group(4)) {
                case "png" -> ImageType.PNG.getContentType();
                case "webp" -> ImageType.WEBP.getContentType();
                default -> ImageType.JPEG.getContentType();
            };
            out.add(new ChatImage(key, type, w, h));
        }
        if (!messageRepository.findUsedImageKeys(distinct).isEmpty()) {
            throw invalid();
        }
        for (String key : distinct) {
            if (!storage.existsPrivate(key)) {
                throw invalid();
            }
        }
        return out;
    }

    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.BAD_REQUEST, "Ảnh không hợp lệ hoặc đã hết hạn, hãy chọn lại ảnh");
    }

    public record ImageFile(byte[] content, String contentType) {
    }

    @Transactional(readOnly = true)
    public ImageFile read(Long messageId, int index, Long userId) {
        TripMessage message = messageRepository.findById(messageId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MESSAGE_NOT_FOUND));
        accessService.require(message.getTripId(), userId, TripRole.VIEWER);
        if (message.isDeleted() || index < 0 || index >= message.getImages().size()) {
            throw new BusinessException(ErrorCode.MESSAGE_NOT_FOUND);
        }
        ChatImage image = message.getImages().get(index);
        StoredObject object = storage.getPrivate(image.getFileKey());
        return new ImageFile(object.content(), image.getFileType());
    }

    /** Xóa object sau khi transaction commit (rollback thì giữ). Lỗi kho chỉ ghi log. */
    void deleteAfterCommit(Collection<String> keys) {
        if (keys.isEmpty()) {
            return;
        }
        List<String> copy = List.copyOf(keys);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            copy.forEach(storage::deletePrivate);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                copy.forEach(storage::deletePrivate);
            }
        });
    }

    /** Xóa chuyến: dòng ảnh đi theo CASCADE, object riêng tư phải xóa tay sau commit. */
    public void deleteFilesOfTripAfterCommit(Long tripId) {
        deleteAfterCommit(messageRepository.findImageKeysByTripId(tripId));
    }

    /** Ảnh tải lên nhưng không gửi (quá 24 giờ, không thuộc tin nào): dọn lúc 3h40 sáng. */
    @Scheduled(cron = "0 40 3 * * *", zone = "Asia/Ho_Chi_Minh")
    public void cleanupOrphans() {
        try {
            int removed = cleanupOrphansOnce();
            if (removed > 0) {
                log.info("Đã dọn {} ảnh chat không được gửi", removed);
            }
        } catch (RuntimeException e) {
            log.warn("Dọn ảnh chat mồ côi lỗi: {}", e.getMessage());
        }
    }

    int cleanupOrphansOnce() {
        Instant cutoff = clock.instant().minus(ORPHAN_AGE);
        List<String> old = storage.listPrivate(PREFIX).stream()
                .filter(o -> o.lastModified() != null && o.lastModified().isBefore(cutoff))
                .map(ObjectInfo::key)
                .toList();
        int removed = 0;
        for (int i = 0; i < old.size(); i += 500) {
            List<String> batch = old.subList(i, Math.min(old.size(), i + 500));
            Set<String> used = new HashSet<>(messageRepository.findUsedImageKeys(batch));
            for (String key : batch) {
                if (!used.contains(key)) {
                    storage.deletePrivate(key);
                    removed++;
                }
            }
        }
        return removed;
    }
}
