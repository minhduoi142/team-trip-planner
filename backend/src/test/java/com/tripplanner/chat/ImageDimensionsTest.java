package com.tripplanner.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.tripplanner.media.ImageType;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class ImageDimensionsTest {

    private static byte[] encode(String format, int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, format, out);
        return out.toByteArray();
    }

    @Test
    void readsPngAndJpegHeaders() throws Exception {
        assertThat(ImageDimensions.of(encode("png", 640, 480), ImageType.PNG))
                .contains(new ImageDimensions.Size(640, 480));
        assertThat(ImageDimensions.of(encode("jpg", 1920, 1080), ImageType.JPEG))
                .contains(new ImageDimensions.Size(1920, 1080));
    }

    @Test
    void readsWebpVariants() {
        // VP8X: canvas 1 + 24 bit little-endian
        byte[] vp8x = new byte[30];
        System.arraycopy("RIFF".getBytes(), 0, vp8x, 0, 4);
        System.arraycopy("WEBPVP8X".getBytes(), 0, vp8x, 8, 8);
        vp8x[24] = (byte) (800 - 1);
        vp8x[25] = (byte) ((800 - 1) >> 8);
        vp8x[27] = (byte) (600 - 1);
        vp8x[28] = (byte) ((600 - 1) >> 8);
        assertThat(ImageDimensions.of(vp8x, ImageType.WEBP)).contains(new ImageDimensions.Size(800, 600));

        // VP8 (lossy): 14 bit ở offset 26 / 28
        byte[] vp8 = new byte[30];
        System.arraycopy("RIFF".getBytes(), 0, vp8, 0, 4);
        System.arraycopy("WEBPVP8 ".getBytes(), 0, vp8, 8, 8);
        vp8[26] = (byte) 0x80;
        vp8[27] = (byte) 0x07;   // 1920
        vp8[28] = (byte) 0x38;
        vp8[29] = (byte) 0x04;   // 1080
        assertThat(ImageDimensions.of(vp8, ImageType.WEBP)).contains(new ImageDimensions.Size(1920, 1080));
    }

    @Test
    void garbageGivesEmpty() {
        assertThat(ImageDimensions.of(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}, ImageType.JPEG)).isEmpty();
        assertThat(ImageDimensions.of(new byte[10], ImageType.PNG)).isEmpty();
    }
}
