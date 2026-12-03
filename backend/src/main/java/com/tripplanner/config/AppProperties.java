package com.tripplanner.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
/**
 * {@code frontendUrl}: nơi trang /share chuyển người dùng tới (vd http://localhost:5173).
 * {@code publicBaseUrl}: địa chỉ công khai của backend, dùng cho URL tuyệt đối trong thẻ og:image.
 */
public record AppProperties(Jwt jwt, Auth auth, Google google, Cors cors, String timezone, Storage storage,
                            String frontendUrl, String publicBaseUrl, Mail mail, Notifications notifications,
                            Weather weather, Chat chat, Ai ai, Push push) {

    /**
     * AI bên ngoài (docs/sdd-chat-summary.md). {@code providers}: thứ tự = thứ tự thử; nhà cung cấp thiếu key thì tự bỏ
     * qua. Gọi theo chuẩn OpenAI Chat Completions (Groq, Cloudflare Workers AI).
     */
    public record Ai(boolean enabled, List<AiProvider> providers, int connectTimeoutMs, int readTimeoutMs,
                     int maxConcurrent, int dailyLimit, AiSummary summary) {

        public List<AiProvider> configuredProviders() {
            return providers == null ? List.of() : providers.stream().filter(AiProvider::isConfigured).toList();
        }

        public boolean isAvailable() {
            return enabled && !configuredProviders().isEmpty();
        }
    }

    /** Một nhà cung cấp AI kiểu OpenAI-compatible. {@code reasoningEffort} trống = không gửi tham số này. */
    public record AiProvider(String label, String baseUrl, String apiKey, String model, boolean strictSchema,
                             String reasoningEffort) {

        public boolean isConfigured() {
            return apiKey != null && !apiKey.isBlank() && baseUrl != null && !baseUrl.isBlank()
                    && !baseUrl.contains("/accounts//")   // Cloudflare thiếu CF_ACCOUNT_ID
                    && model != null && !model.isBlank();
        }
    }

    /** Giới hạn và kích thước của tóm tắt chat (docs/sdd-chat-summary.md 5.7, 5.11). */
    public record AiSummary(int userPerHour, int tripPerDay, int maxMessages, int maxChars, int maxBodyChars,
                            int minMessages, int contextMessages, int maxOutputTokens, int cacheTtlMinutes,
                            int cacheMaxEntries) {
    }

    /**
     * Chat nhóm (docs/sdd-trip-chat.md). Giới hạn kết nối WebSocket để giữ RAM trên VPS nhỏ; quá giới hạn thì
     * client tự chuyển sang hỏi định kỳ qua REST.
     */
    public record Chat(boolean enabled, int maxConnections, int maxConnectionsPerUser, int editWindowMinutes,
                       boolean linkPreviewEnabled) {
    }

    /** Người gửi email. {@code from} trống thì dùng {@code spring.mail.username}. */
    public record Mail(String from, String fromName) {
    }

    /**
     * Thông báo email (docs/sdd-email-notifications.md). {@code schedulerEnabled=false} (profile test) tắt mọi
     * job @Scheduled của thông báo; test gọi trực tiếp {@code runOnce()}.
     */
    public record Notifications(boolean schedulerEnabled, long dispatchIntervalMs, int batchSize, int dailyLimit,
                         int delayMinutes, List<Integer> countdownDays, String countdownCron,
                         int countdownMaxDays, int countdownEmailDailyDays, Reminder reminder) {

        public Notifications {
            countdownDays = countdownDays == null ? List.of() : List.copyOf(countdownDays);
            countdownMaxDays = countdownMaxDays <= 0 ? 365 : countdownMaxDays;
            if (reminder == null) {
                reminder = new Reminder(true, 14, 60, java.time.DayOfWeek.MONDAY, 0.7);
            }
        }
    }

    /**
     * Nhắc chốt ngày (docs/sdd-pwa-push.md §3.2): nhóm im ắng quá {@code weeklyAfterIdleDays} ngày thì chỉ nhắc vào
     * {@code weeklyDay}, quá {@code stopAfterIdleDays} thì dừng; Trưởng nhóm được báo "đủ người để chốt" khi khung tốt
     * nhất có ≥ {@code readyRatio} thành viên rảnh.
     */
    public record Reminder(boolean enabled, int weeklyAfterIdleDays, int stopAfterIdleDays,
                           java.time.DayOfWeek weeklyDay, double readyRatio) {

        public Reminder {
            if (weeklyDay == null) {
                weeklyDay = java.time.DayOfWeek.MONDAY;
            }
        }
    }

    /**
     * Web Push (docs/sdd-pwa-push.md §5.11). Khoá VAPID dạng base64url: public = điểm P-256 không nén (65 byte),
     * private = số bí mật d (32 byte). {@code vapidSubject}: {@code mailto:…} hoặc {@code https://…}.
     */
    public record Push(boolean enabled, String vapidPublicKey, String vapidPrivateKey, String vapidSubject,
                       List<String> allowedHosts, long dispatchIntervalMs, int maxDevicesPerUser,
                       int maxPerUserPerDay, int connectTimeoutMs, int readTimeoutMs) {

        public Push {
            allowedHosts = allowedHosts == null ? List.of() : allowedHosts.stream()
                    .map(String::trim).filter(h -> !h.isEmpty()).map(String::toLowerCase).toList();
            maxDevicesPerUser = maxDevicesPerUser <= 0 ? 10 : maxDevicesPerUser;
            maxPerUserPerDay = maxPerUserPerDay <= 0 ? 50 : maxPerUserPerDay;
            connectTimeoutMs = connectTimeoutMs <= 0 ? 3000 : connectTimeoutMs;
            readTimeoutMs = readTimeoutMs <= 0 ? 5000 : readTimeoutMs;
        }

        /** Bật + có đủ cặp khoá VAPID. */
        public boolean isConfigured() {
            return enabled && vapidPublicKey != null && !vapidPublicKey.isBlank()
                    && vapidPrivateKey != null && !vapidPrivateKey.isBlank();
        }
    }

    /**
     * Dự báo thời tiết Open-Meteo (docs/sdd-weather.md). {@code apiKey} trống = gói miễn phí.
     * {@code photonUrl}: tìm địa điểm chi tiết (OpenStreetMap); trống = chỉ dùng geocoding của Open-Meteo.
     * Cache trong bộ nhớ: tươi {@code cacheTtlMinutes}, dùng bản cũ tối đa {@code staleMaxHours} khi API lỗi,
     * nhớ lỗi {@code negativeTtlSeconds}, tối đa {@code maxEntries} vị trí.
     */
    public record Weather(boolean enabled, String forecastUrl, String geocodingUrl, String photonUrl,
                          String archiveUrl, String apiKey,
                          int forecastDays, int cacheTtlMinutes, int staleMaxHours, int negativeTtlSeconds,
                          int maxEntries, int connectTimeoutMs, int readTimeoutMs) {
    }

    /**
     * Kho ảnh chuẩn S3. {@code publicUrl}: địa chỉ trình duyệt dùng để tải ảnh (mặc định = endpoint).
     * {@code privateBucket}: bucket KHÔNG đọc công khai cho giấy tờ chuyến đi (docs/sdd-trip-documents.md).
     */
    public record Storage(String endpoint, String accessKey, String secretKey, String bucket, String publicUrl,
                          String privateBucket) {

        public boolean isConfigured() {
            return endpoint != null && !endpoint.isBlank();
        }

        public String effectivePublicUrl() {
            String base = publicUrl != null && !publicUrl.isBlank() ? publicUrl : endpoint;
            return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        }
    }

    /** Access token JWT: sống ngắn, FE chỉ giữ trong bộ nhớ. */
    public record Jwt(String secret, int accessTtlMinutes) {
    }

    /**
     * Refresh token (docs/sdd-refresh-token.md): hạn trượt {@code refreshTtlDays}, hạn tuyệt đối của họ
     * {@code familyMaxDays}, grace window cho 2 tab làm mới cùng lúc {@code reuseGraceSeconds}.
     */
    public record Auth(int refreshTtlDays, int familyMaxDays, int reuseGraceSeconds,
                       boolean cookieSecure, String cookieSameSite) {
    }

    public record Google(String clientId) {

        public boolean isConfigured() {
            return clientId != null && !clientId.isBlank();
        }
    }

    public record Cors(List<String> allowedOrigins) {
    }
}
