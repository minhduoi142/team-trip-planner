package com.tripplanner.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripplanner.auth.UserLoggedOutAll;
import com.tripplanner.common.BusinessException;
import com.tripplanner.common.ErrorCode;
import com.tripplanner.config.AppProperties;
import com.tripplanner.push.PushPayloadBuilder.PushContent;
import com.tripplanner.push.WebPushSender.Message;
import com.tripplanner.push.WebPushSender.Outcome;
import com.tripplanner.push.dto.PushDtos.PushConfigResponse;
import com.tripplanner.push.dto.PushDtos.PushDeviceResponse;
import com.tripplanner.push.dto.PushDtos.PushSubscriptionRequest;
import com.tripplanner.push.dto.PushDtos.PushTestResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Đăng ký / liệt kê / xoá thiết bị nhận thông báo đẩy, gửi thử (docs/sdd-pwa-push.md §5.3). */
@Slf4j
@Service
public class PushSubscriptionService {

    static final int SUBSCRIBE_PER_MINUTE = 10;
    static final int TEST_PER_MINUTE = 3;

    private final PushSubscriptionRepository repository;
    private final VapidKeys keys;
    private final WebPushSender sender;
    private final PushEndpointPolicy policy;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final int maxDevices;
    private final Map<String, Deque<Instant>> rateWindows = new ConcurrentHashMap<>();

    public PushSubscriptionService(PushSubscriptionRepository repository, VapidKeys keys, WebPushSender sender,
                                   ObjectMapper objectMapper, Clock clock, AppProperties properties) {
        this.repository = repository;
        this.keys = keys;
        this.sender = sender;
        this.policy = new PushEndpointPolicy(properties.push().allowedHosts());
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.maxDevices = properties.push().maxDevicesPerUser();
    }

    public PushConfigResponse config() {
        return new PushConfigResponse(keys.available(), keys.available() ? keys.publicKeyBase64() : null);
    }

    /**
     * Upsert theo endpoint. Endpoint đã thuộc người khác (máy dùng chung, người trước chưa tắt) thì chuyển sang người
     * đang đăng nhập. Vượt {@code max-devices-per-user} thì xoá thiết bị lâu không thấy nhất.
     */
    @Transactional
    public PushDeviceResponse subscribe(Long userId, PushSubscriptionRequest request, String userAgent) {
        requireAvailable();
        rateLimit("sub:" + userId, SUBSCRIBE_PER_MINUTE);
        String endpoint = request.endpoint().trim();
        if (policy.check(endpoint).isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_PUSH_SUBSCRIPTION);
        }
        String p256dh = request.keys().p256dh().trim();
        String auth = request.keys().auth().trim();
        try {
            WebPushEncryption.decodePublicKey(WebPushEncryption.base64Url(p256dh));
            if (WebPushEncryption.base64Url(auth).length != 16) {
                throw new IllegalArgumentException("auth phải dài 16 byte");
            }
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.INVALID_PUSH_SUBSCRIPTION);
        }

        Instant now = clock.instant();
        String hash = sha256(endpoint);
        PushSubscription subscription = repository.findByEndpointHash(hash).orElseGet(() -> PushSubscription.builder()
                .endpoint(endpoint).endpointHash(hash).createdAt(now).failureCount(0).build());
        subscription.setUserId(userId);
        subscription.setP256dh(p256dh);
        subscription.setAuthSecret(auth);
        subscription.setDeviceLabel(truncate(DeviceLabels.fromUserAgent(userAgent), 60));
        subscription.setLastSeenAt(now);
        subscription.setFailureCount(0);
        repository.save(subscription);

        List<PushSubscription> devices = repository.findByUserIdOrderByLastSeenAtDesc(userId);
        if (devices.size() > maxDevices) {
            repository.deleteAll(devices.subList(maxDevices, devices.size()));
        }
        return toResponse(subscription);
    }

    @Transactional(readOnly = true)
    public List<PushDeviceResponse> devices(Long userId) {
        return repository.findByUserIdOrderByLastSeenAtDesc(userId).stream().map(PushSubscriptionService::toResponse)
                .toList();
    }

    @Transactional
    public void delete(Long userId, Long id) {
        PushSubscription subscription = repository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PUSH_DEVICE_NOT_FOUND));
        repository.delete(subscription);
    }

    /** Gửi ngay (không qua outbox) 1 thông báo thử tới mọi thiết bị của người dùng. */
    public PushTestResponse sendTest(Long userId) {
        requireAvailable();
        rateLimit("test:" + userId, TEST_PER_MINUTE);
        List<PushSubscription> devices = repository.findByUserIdOrderByLastSeenAtDesc(userId);
        PushContent content = new PushContent("Trip Planner", "Thông báo thử thành công 🎉", "/trips", "test", null,
                600, "normal");
        byte[] payload = PushPayloadBuilder.json(objectMapper, userId, content, clock.instant());
        int delivered = 0;
        for (PushSubscription device : devices) {
            Outcome outcome = sender.send(new Message(device.getEndpoint(), device.getP256dh(),
                    device.getAuthSecret(), payload, content.ttlSeconds(), content.urgency(), content.topic())).outcome();
            if (outcome == Outcome.DELIVERED) {
                delivered++;
                repository.markSuccess(device.getId(), clock.instant());
            } else if (outcome == Outcome.GONE) {
                repository.deleteById(device.getId());
            }
        }
        return new PushTestResponse(delivered, devices.size());
    }

    /** "Đăng xuất mọi thiết bị": không thiết bị nào được nhận thông báo của người này nữa. */
    @EventListener
    @Transactional
    public void onLoggedOutAll(UserLoggedOutAll event) {
        int deleted = repository.deleteAllOfUser(event.userId());
        if (deleted > 0) {
            log.info("Đăng xuất mọi thiết bị: xoá {} đăng ký thông báo đẩy của user {}", deleted, event.userId());
        }
    }

    // ---------------------------------------------------------------- helpers

    private void requireAvailable() {
        if (!keys.available()) {
            throw new BusinessException(ErrorCode.PUSH_DISABLED);
        }
    }

    private void rateLimit(String key, int perMinute) {
        Instant now = clock.instant();
        Deque<Instant> window = rateWindows.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && window.peekFirst().isBefore(now.minus(Duration.ofMinutes(1)))) {
                window.pollFirst();
            }
            if (window.size() >= perMinute) {
                throw new BusinessException(ErrorCode.PUSH_RATE_LIMITED);
            }
            window.addLast(now);
        }
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static PushDeviceResponse toResponse(PushSubscription s) {
        return new PushDeviceResponse(s.getId(), s.getDeviceLabel(), s.getCreatedAt(), s.getLastSeenAt(),
                s.getLastSuccessAt());
    }
}
