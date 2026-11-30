package com.tripplanner.ai;

/**
 * Cổng gọi AI bên ngoài (docs/sdd-chat-summary.md 5.1). Test mock interface này, không gọi mạng.
 * Mọi lỗi tạm thời / cấu hình → {@link AiUnavailableException}; bị bộ lọc nội dung chặn → {@link AiBlockedException}.
 */
public interface AiGateway {

    /** Gọi model, yêu cầu trả về JSON theo {@link AiRequest#jsonSchema()}. Chỉ trả chuỗi JSON thô, chưa kiểm. */
    AiResult generateJson(AiRequest request);
}
