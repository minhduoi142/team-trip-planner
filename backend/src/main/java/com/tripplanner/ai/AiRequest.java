package com.tripplanner.ai;

import java.util.Map;

/**
 * Một lượt gọi AI. {@code purpose} chỉ để ghi log (vd "chat-summary").
 * {@code jsonSchema}: JSON Schema của output, {@code schemaName}: tên schema gửi kèm (chuẩn OpenAI).
 */
public record AiRequest(String purpose, String systemPrompt, String userText, String schemaName,
                        Map<String, Object> jsonSchema, int maxOutputTokens) {
}
