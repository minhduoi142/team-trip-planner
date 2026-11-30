package com.tripplanner.ai;

/**
 * Không gọi được AI. {@code retryable = true}: lỗi tạm thời (429, 5xx, timeout, mạng) → được thử nhà cung cấp dự
 * phòng. {@code false}: sai cấu hình (401/403/400/404), output bị cắt cụt… → không thử chỗ khác.
 * {@code busy = true}: đang đủ số lượt gọi đồng thời.
 */
public class AiUnavailableException extends RuntimeException {

    private final boolean retryable;
    private final boolean busy;
    /** Giây nên chờ trước khi gọi lại nhà cung cấp này (header retry-after của 429); null nếu không có. */
    private final Long retryAfterSeconds;

    public AiUnavailableException(String message, boolean retryable) {
        this(message, retryable, false, null, null);
    }

    public AiUnavailableException(String message, boolean retryable, Throwable cause) {
        this(message, retryable, false, null, cause);
    }

    private AiUnavailableException(String message, boolean retryable, boolean busy, Long retryAfterSeconds,
                                   Throwable cause) {
        super(message, cause);
        this.retryable = retryable;
        this.busy = busy;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public static AiUnavailableException rateLimited(String message, Long retryAfterSeconds) {
        return new AiUnavailableException(message, true, false, retryAfterSeconds, null);
    }

    public static AiUnavailableException busy() {
        return new AiUnavailableException("Đang đủ số lượt gọi AI đồng thời", false, true, null, null);
    }

    public boolean isRetryable() {
        return retryable;
    }

    public boolean isBusy() {
        return busy;
    }

    public Long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
