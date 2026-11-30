package com.tripplanner.chat;

import com.tripplanner.media.ImageType;
import java.util.Optional;

/**
 * Đọc chiều rộng / cao từ header ảnh JPEG / PNG / WebP mà không giải mã ảnh (tiết kiệm RAM: không dùng ImageIO).
 * Để FE giữ chỗ đúng tỉ lệ trước khi ảnh tải xong. Lớp thuần; không đọc được thì rỗng.
 */
public final class ImageDimensions {

    public record Size(int width, int height) {
    }

    private static final int MAX_SIDE = 100_000;

    private ImageDimensions() {
    }

    public static Optional<Size> of(byte[] b, ImageType type) {
        try {
            Size s = switch (type) {
                case PNG -> png(b);
                case JPEG -> jpeg(b);
                case WEBP -> webp(b);
            };
            return s != null && s.width() > 0 && s.height() > 0 && s.width() < MAX_SIDE && s.height() < MAX_SIDE
                    ? Optional.of(s) : Optional.empty();
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private static Size png(byte[] b) {
        if (b.length < 24) {
            return null;
        }
        return new Size(be32(b, 16), be32(b, 20));
    }

    private static Size jpeg(byte[] b) {
        int i = 2;
        while (i + 9 < b.length) {
            if ((b[i] & 0xFF) != 0xFF) {
                i++;
                continue;
            }
            int marker = b[i + 1] & 0xFF;
            if (marker == 0xFF) {
                i++;
                continue;
            }
            if (marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                i += 2;
                continue;
            }
            boolean sof = marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
            if (sof) {
                return new Size(be16(b, i + 7), be16(b, i + 5));
            }
            int len = be16(b, i + 2);
            if (len < 2) {
                return null;
            }
            i += 2 + len;
        }
        return null;
    }

    private static Size webp(byte[] b) {
        if (b.length < 30) {
            return null;
        }
        String chunk = new String(b, 12, 4, java.nio.charset.StandardCharsets.US_ASCII);
        return switch (chunk) {
            case "VP8 " -> new Size(le16(b, 26) & 0x3FFF, le16(b, 28) & 0x3FFF);
            case "VP8L" -> {
                int b1 = b[21] & 0xFF;
                int b2 = b[22] & 0xFF;
                int b3 = b[23] & 0xFF;
                int b4 = b[24] & 0xFF;
                int w = 1 + (((b2 & 0x3F) << 8) | b1);
                int h = 1 + (((b4 & 0x0F) << 10) | (b3 << 2) | ((b2 & 0xC0) >> 6));
                yield new Size(w, h);
            }
            case "VP8X" -> new Size(1 + le24(b, 24), 1 + le24(b, 27));
            default -> null;
        };
    }

    private static int be16(byte[] b, int o) {
        return ((b[o] & 0xFF) << 8) | (b[o + 1] & 0xFF);
    }

    private static int be32(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    private static int le16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    private static int le24(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16);
    }
}
