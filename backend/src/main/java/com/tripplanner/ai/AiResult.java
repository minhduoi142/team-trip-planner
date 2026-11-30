package com.tripplanner.ai;

/** Kết quả thô: chuỗi JSON model trả về + nhà cung cấp đã trả lời + số token (để ghi log). */
public record AiResult(String json, String providerLabel, AiUsage usage) {
}
