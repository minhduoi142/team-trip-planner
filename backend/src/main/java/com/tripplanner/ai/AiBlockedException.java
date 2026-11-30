package com.tripplanner.ai;

/** Bộ lọc nội dung của nhà cung cấp từ chối. Không thử nhà cung cấp khác. */
public class AiBlockedException extends RuntimeException {

    public AiBlockedException(String message) {
        super(message);
    }
}
