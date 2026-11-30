package com.tripplanner.ai;

/** Khi AI tắt hoặc không có nhà cung cấp nào đủ cấu hình: không gọi ra ngoài. */
public class DisabledAiGateway implements AiGateway {

    @Override
    public AiResult generateJson(AiRequest request) {
        throw new AiUnavailableException("Tính năng AI đang tắt", false);
    }
}
