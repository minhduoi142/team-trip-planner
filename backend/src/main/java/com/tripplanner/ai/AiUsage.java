package com.tripplanner.ai;

/** Số token của một lượt gọi; 0 nếu nhà cung cấp không báo. */
public record AiUsage(int promptTokens, int outputTokens) {

    public static final AiUsage NONE = new AiUsage(0, 0);
}
