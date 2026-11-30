package com.tripplanner.chat.link;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripplanner.media.ImageType;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Lấy xem trước link qua {@link SafeHttpClient} (docs/sdd-trip-chat.md 5.2):
 * <ul>
 *   <li>YouTube: oEmbed lấy tiêu đề + kênh; ảnh hiện thẳng từ i.ytimg.com theo videoId đã kiểm.</li>
 *   <li>TikTok: oEmbed; có thumbnail_url trên CDN TikTok thì tải về (link ảnh có chữ ký, hết hạn sau vài ngày).</li>
 *   <li>Trang thường: HTML ≤ 512 KB → og:*; og:image ≤ 1 MB, kiểm magic bytes.</li>
 * </ul>
 */
@Slf4j
@Component
public class HttpLinkPreviewSource implements LinkPreviewSource {

    static final int MAX_HTML = 512 * 1024;
    static final int MAX_IMAGE = 1024 * 1024;
    static final int MAX_JSON = 64 * 1024;

    private final SafeHttpClient http = new SafeHttpClient(SafeUrl.SYSTEM);
    private final ObjectMapper json;

    public HttpLinkPreviewSource(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public Fetched fetch(String normalizedUrl) throws Exception {
        URI uri = URI.create(normalizedUrl);
        Optional<String> videoId = KnownSites.youtubeId(uri);
        if (videoId.isPresent()) {
            return youtube(videoId.get());
        }
        if (KnownSites.isTikTok(uri)) {
            return tiktok(normalizedUrl);
        }
        return html(uri);
    }

    private Fetched youtube(String videoId) {
        String image = "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg";
        String title = null;
        String channel = null;
        try {
            JsonNode node = oembed("https://www.youtube.com/oembed?format=json&url="
                    + enc("https://www.youtube.com/watch?v=" + videoId));
            title = text(node, "title", OpenGraphParser.MAX_TITLE);
            channel = text(node, "author_name", OpenGraphParser.MAX_DESCRIPTION);
        } catch (Exception e) {
            log.debug("oEmbed YouTube lỗi: {}", e.getMessage());   // vẫn có ảnh
        }
        return new Fetched("YouTube", title, channel, image, null, null);
    }

    private Fetched tiktok(String url) throws Exception {
        JsonNode node = oembed("https://www.tiktok.com/oembed?url=" + enc(url));
        String title = text(node, "title", OpenGraphParser.MAX_TITLE);
        String author = text(node, "author_name", OpenGraphParser.MAX_DESCRIPTION);
        byte[] image = null;
        ImageType type = null;
        String thumb = text(node, "thumbnail_url", 2000);
        if (thumb != null) {
            try {
                URI thumbUri = URI.create(thumb);
                if (KnownSites.isTikTokCdn(thumbUri)) {
                    image = downloadImage(thumbUri);
                    type = image == null ? null : ImageType.detect(image).orElse(null);
                    if (type == null) {
                        image = null;
                    }
                }
            } catch (Exception e) {
                log.debug("Tải ảnh TikTok lỗi: {}", e.getMessage());
            }
        }
        return new Fetched("TikTok", title, author, null, image, type);
    }

    private Fetched html(URI uri) throws Exception {
        SafeHttpClient.Response res = http.get(uri, MAX_HTML, true,
                ct -> ct.equals("text/html") || ct.equals("application/xhtml+xml"));
        OpenGraphParser.OgData og = OpenGraphParser.parse(res.body(), res.finalUri().toString());
        byte[] image = null;
        ImageType type = null;
        if (og.imageUrl() != null) {
            try {
                image = downloadImage(URI.create(og.imageUrl()));
                type = image == null ? null : ImageType.detect(image).orElse(null);
                if (type == null) {
                    image = null;   // gif / avif / svg… không hỗ trợ: bỏ ảnh, giữ chữ
                }
            } catch (Exception e) {
                log.debug("Tải og:image lỗi: {}", e.getMessage());
            }
        }
        String site = og.siteName() != null ? og.siteName() : KnownSites.host(res.finalUri());
        return new Fetched(site, og.title(), og.description(), null, image, type);
    }

    private byte[] downloadImage(URI uri) throws Exception {
        return http.get(uri, MAX_IMAGE, false, ct -> ct.startsWith("image/") || ct.isEmpty()
                || ct.equals("application/octet-stream")).body();
    }

    private JsonNode oembed(String url) throws Exception {
        SafeHttpClient.Response res = http.get(URI.create(url), MAX_JSON, false,
                ct -> ct.contains("json") || ct.startsWith("text/"));
        return json.readTree(new String(res.body(), StandardCharsets.UTF_8));
    }

    private static String text(JsonNode node, String field, int max) {
        JsonNode v = node.get(field);
        if (v == null || !v.isTextual() || v.asText().isBlank()) {
            return null;
        }
        return OpenGraphParser.clip(v.asText().replaceAll("\\s+", " ").strip(), max);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
