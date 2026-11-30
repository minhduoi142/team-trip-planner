package com.tripplanner.chat.link;

import com.tripplanner.media.ImageType;

/**
 * Nơi lấy thông tin xem trước của một URL (đi ra Internet). Tách interface để test thay bằng mock, không gọi mạng thật.
 */
public interface LinkPreviewSource {

    /**
     * @param directImageUrl ảnh hiện THẲNG từ nguồn (chỉ YouTube, server tự dựng từ videoId)
     * @param image          ảnh thumbnail đã tải về (≤ 1 MB, đã kiểm magic bytes), để lưu bucket công khai
     */
    record Fetched(String siteName, String title, String description, String directImageUrl, byte[] image,
                   ImageType imageType) {
        public boolean isEmpty() {
            return title == null && description == null && directImageUrl == null && image == null;
        }
    }

    /** @throws Exception khi URL không an toàn, mạng lỗi, trang lỗi… (→ FAILED) */
    Fetched fetch(String normalizedUrl) throws Exception;
}
