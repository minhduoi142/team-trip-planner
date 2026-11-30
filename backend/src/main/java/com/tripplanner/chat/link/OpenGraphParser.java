package com.tripplanner.chat.link;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

/**
 * Đọc og:title / og:description / og:image / og:site_name (dự phòng {@code <title>}, meta description, twitter:*)
 * từ HTML đã tải an toàn (docs/sdd-trip-chat.md 5.2 bước 4). Lớp thuần; HTML hỏng không ném lỗi.
 */
public final class OpenGraphParser {

    public record OgData(String siteName, String title, String description, String imageUrl) {
        public boolean isEmpty() {
            return title == null && description == null && imageUrl == null;
        }
    }

    static final int MAX_SITE = 100;
    static final int MAX_TITLE = 300;
    static final int MAX_DESCRIPTION = 500;

    private OpenGraphParser() {
    }

    public static OgData parse(byte[] html, String baseUri) {
        Document doc;
        try {
            // charset null: Jsoup tự đọc từ BOM / <meta charset>, mặc định UTF-8
            doc = Jsoup.parse(new ByteArrayInputStream(html), (String) null, baseUri);
        } catch (IOException | RuntimeException e) {
            return new OgData(null, null, null, null);
        }
        String site = meta(doc, "og:site_name");
        String title = first(meta(doc, "og:title"), meta(doc, "twitter:title"), doc.title());
        String description = first(meta(doc, "og:description"), meta(doc, "twitter:description"),
                meta(doc, "description"));
        String image = first(metaAbs(doc, "og:image:secure_url"), metaAbs(doc, "og:image"),
                metaAbs(doc, "og:image:url"), metaAbs(doc, "twitter:image"), metaAbs(doc, "twitter:image:src"));
        if (image != null && !image.startsWith("http://") && !image.startsWith("https://")) {
            image = null;
        }
        return new OgData(clip(site, MAX_SITE), clip(title, MAX_TITLE), clip(description, MAX_DESCRIPTION),
                image != null && image.length() <= 2000 ? image : null);
    }

    public static OgData parse(String html, String baseUri) {
        return parse(html.getBytes(Charset.forName("UTF-8")), baseUri);
    }

    private static String meta(Document doc, String key) {
        Element el = doc.selectFirst("meta[property=" + key + "], meta[name=" + key + "]");
        return el == null ? null : blankToNull(el.attr("content"));
    }

    private static String metaAbs(Document doc, String key) {
        Element el = doc.selectFirst("meta[property=" + key + "], meta[name=" + key + "]");
        if (el == null || el.attr("content").isBlank()) {
            return null;
        }
        String abs = el.absUrl("content");
        return blankToNull(abs.isEmpty() ? el.attr("content") : abs);
    }

    private static String first(String... values) {
        for (String v : values) {
            String b = blankToNull(v);
            if (b != null) {
                return b;
            }
        }
        return null;
    }

    private static String blankToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.replaceAll("\\s+", " ").strip();
        return t.isEmpty() ? null : t;
    }

    static String clip(String s, int max) {
        if (s == null) {
            return null;
        }
        if (s.length() <= max) {
            return s;
        }
        int end = max - 1;
        if (Character.isHighSurrogate(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(0, end) + "…";
    }
}
