package com.tripplanner.chat.link;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Nhận diện YouTube / TikTok (docs/sdd-trip-chat.md 5.2 bước 3). Lớp thuần. */
public final class KnownSites {

    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");

    private KnownSites() {
    }

    /** videoId (đúng 11 ký tự) của link YouTube, hoặc rỗng. */
    public static Optional<String> youtubeId(URI uri) {
        String host = host(uri);
        String path = uri.getPath() == null ? "" : uri.getPath();
        String candidate = null;
        if (host.equals("youtu.be")) {
            candidate = firstSegment(path);
        } else if (host.equals("youtube.com") || host.endsWith(".youtube.com")
                || host.equals("youtube-nocookie.com") || host.endsWith(".youtube-nocookie.com")) {
            if (path.equals("/watch")) {
                candidate = queryParam(uri.getRawQuery(), "v");
            } else {
                for (String prefix : new String[] {"/shorts/", "/embed/", "/live/", "/v/"}) {
                    if (path.startsWith(prefix)) {
                        candidate = firstSegment(path.substring(prefix.length() - 1));
                    }
                }
            }
        }
        return candidate != null && VIDEO_ID.matcher(candidate).matches() ? Optional.of(candidate) : Optional.empty();
    }

    public static boolean isTikTok(URI uri) {
        String host = host(uri);
        return host.equals("tiktok.com") || host.endsWith(".tiktok.com");
    }

    /** Ảnh TikTok trả trong oEmbed phải nằm trên CDN của TikTok. */
    public static boolean isTikTokCdn(URI uri) {
        String host = host(uri);
        return host.contains("tiktokcdn") || host.endsWith(".ibyteimg.com") || host.endsWith(".byteimg.com");
    }

    static String host(URI uri) {
        String h = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        return h.startsWith("www.") ? h.substring(4) : h;
    }

    private static String firstSegment(String path) {
        String p = path.startsWith("/") ? path.substring(1) : path;
        int slash = p.indexOf('/');
        return slash >= 0 ? p.substring(0, slash) : p;
    }

    private static String queryParam(String rawQuery, String name) {
        if (rawQuery == null) {
            return null;
        }
        for (String pair : rawQuery.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2 && kv[0].equals(name)) {
                return kv[1];
            }
        }
        return null;
    }
}
