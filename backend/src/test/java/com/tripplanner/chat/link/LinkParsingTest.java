package com.tripplanner.chat.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** LinkExtractor, KnownSites, OpenGraphParser, đọc chunked của SafeHttpClient. */
class LinkParsingTest {

    @Test
    void extractsFirstUrlAndStripsTrailingPunctuation() {
        assertThat(LinkExtractor.firstUrl("Xem quán này nhé: https://example.com/quan-an. Ngon lắm!"))
                .contains("https://example.com/quan-an");
        assertThat(LinkExtractor.firstUrl("(https://example.com/a)")).contains("https://example.com/a");
        assertThat(LinkExtractor.firstUrl("2 link https://a.com/1 và https://b.com/2")).contains("https://a.com/1");
        assertThat(LinkExtractor.firstUrl("không có link")).isEmpty();
        assertThat(LinkExtractor.firstUrl("javascript:alert(1) ftp://x.y/z")).isEmpty();
        assertThat(LinkExtractor.firstUrl(null)).isEmpty();
    }

    @Test
    void normalizesHostFragmentPortAndTrackingParams() {
        assertThat(LinkExtractor.normalize("HTTPS://WWW.Example.COM:443/Path?utm_source=fb&id=5&fbclid=x#top"))
                .contains("https://www.example.com/Path?id=5");
        assertThat(LinkExtractor.normalize("http://example.com")).contains("http://example.com/");
        assertThat(LinkExtractor.normalize("https://youtu.be/dQw4w9WgXcQ?si=abc"))
                .contains("https://youtu.be/dQw4w9WgXcQ");
        assertThat(LinkExtractor.normalize("https://example.com:8443/x")).contains("https://example.com:8443/x");
        assertThat(LinkExtractor.normalize("https://u:p@example.com/")).isEmpty();
        // cùng URL sau chuẩn hóa → cùng hash
        assertThat(LinkExtractor.hash(LinkExtractor.normalize("https://Example.com/?utm_x=1").orElseThrow()))
                .isEqualTo(LinkExtractor.hash(LinkExtractor.normalize("https://example.com/#a").orElseThrow()))
                .hasSize(64);
    }

    @Test
    void recognizesYoutubeAndTiktok() {
        assertThat(KnownSites.youtubeId(URI.create("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=10")))
                .contains("dQw4w9WgXcQ");
        assertThat(KnownSites.youtubeId(URI.create("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))).isPresent();
        assertThat(KnownSites.youtubeId(URI.create("https://youtu.be/dQw4w9WgXcQ"))).contains("dQw4w9WgXcQ");
        assertThat(KnownSites.youtubeId(URI.create("https://youtube.com/shorts/dQw4w9WgXcQ"))).isPresent();
        assertThat(KnownSites.youtubeId(URI.create("https://www.youtube.com/embed/dQw4w9WgXcQ"))).isPresent();
        assertThat(KnownSites.youtubeId(URI.create("https://www.youtube.com/watch?v=short"))).isEmpty();
        assertThat(KnownSites.youtubeId(URI.create("https://evilyoutube.com/watch?v=dQw4w9WgXcQ"))).isEmpty();
        assertThat(KnownSites.youtubeId(URI.create("https://www.youtube.com/@kenh"))).isEmpty();
        assertThat(KnownSites.isTikTok(URI.create("https://www.tiktok.com/@a/video/1"))).isTrue();
        assertThat(KnownSites.isTikTok(URI.create("https://vm.tiktok.com/ZS123/"))).isTrue();
        assertThat(KnownSites.isTikTok(URI.create("https://nottiktok.com/"))).isFalse();
        assertThat(KnownSites.isTikTokCdn(URI.create("https://p16-sign-sg.tiktokcdn.com/x.jpeg"))).isTrue();
        assertThat(KnownSites.isTikTokCdn(URI.create("https://evil.com/tiktokcdn.jpeg"))).isFalse();
    }

    @Test
    void parsesOpenGraphWithFallbacks() {
        OpenGraphParser.OgData og = OpenGraphParser.parse("""
                <html><head>
                <meta property="og:site_name" content="Foody">
                <meta property="og:title" content="  Lẩu gà lá é
                   Tao Ngộ ">
                <meta property="og:image" content="/img/cover.jpg">
                <meta name="description" content="Quán lẩu ngon ở Đà Lạt">
                <title>Không dùng</title></head><body></body></html>
                """, "https://www.foody.vn/da-lat/lau");
        assertThat(og.siteName()).isEqualTo("Foody");
        assertThat(og.title()).isEqualTo("Lẩu gà lá é Tao Ngộ");
        assertThat(og.description()).isEqualTo("Quán lẩu ngon ở Đà Lạt");
        assertThat(og.imageUrl()).isEqualTo("https://www.foody.vn/img/cover.jpg");

        OpenGraphParser.OgData plain = OpenGraphParser.parse("<title>Trang thường</title>", "https://x.vn/");
        assertThat(plain.title()).isEqualTo("Trang thường");
        assertThat(plain.imageUrl()).isNull();

        OpenGraphParser.OgData bad = OpenGraphParser.parse("<meta property=og:image content='javascript:x'><<<",
                "https://x.vn/");
        assertThat(bad.imageUrl()).isNull();
        assertThat(OpenGraphParser.parse("<title>" + "a".repeat(1000) + "</title>", "https://x.vn/").title())
                .hasSize(OpenGraphParser.MAX_TITLE);
    }

    @Test
    void decodesChunkedBody() throws Exception {
        String raw = "4\r\nWiki\r\n6;ext=1\r\npedia \r\nE\r\nin \r\n\r\nchunks.\r\n0\r\n\r\n";
        var in = new SafeHttpClient.ChunkedInputStream(new ByteArrayInputStream(raw.getBytes(StandardCharsets.US_ASCII)));
        assertThat(new String(in.readAllBytes(), StandardCharsets.US_ASCII)).isEqualTo("Wikipedia in \r\n\r\nchunks.");
    }
}
