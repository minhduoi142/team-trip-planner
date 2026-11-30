package com.tripplanner.chat.link;

import java.net.IDN;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tách URL http/https ĐẦU TIÊN trong tin nhắn và chuẩn hóa (docs/sdd-trip-chat.md 5.2): bỏ dấu câu dính cuối, bỏ
 * {@code #fragment}, bỏ tham số theo dõi (utm_*, fbclid, gclid, si…), tên miền viết thường / punycode, bỏ cổng mặc
 * định. Lớp thuần. Phải khớp cách FE tách link (lib/chat.ts linkify) về chuyện dấu câu cuối.
 */
public final class LinkExtractor {

    static final int MAX_URL = 2000;
    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"']+", Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING = Pattern.compile("[.,!?;:)\\]}'\"]+$");
    private static final Set<String> TRACKING = Set.of("fbclid", "gclid", "dclid", "msclkid", "si", "igshid",
            "igsh", "mc_cid", "mc_eid", "_ga", "ref_src", "feature", "is_from_webapp", "sender_device", "_r", "_t");

    private LinkExtractor() {
    }

    public static Optional<String> firstUrl(String text) {
        if (text == null || text.isEmpty()) {
            return Optional.empty();
        }
        Matcher m = URL.matcher(text);
        while (m.find()) {
            String raw = TRAILING.matcher(m.group()).replaceFirst("");
            Optional<String> normalized = normalize(raw);
            if (normalized.isPresent()) {
                return normalized;
            }
        }
        return Optional.empty();
    }

    public static Optional<String> normalize(String raw) {
        try {
            URI uri = new URI(raw);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                return Optional.empty();
            }
            String host = uri.getHost();
            if (host == null) {
                // Tên miền có dấu (IDN): URI không nhận ra host → tự tách
                String authority = uri.getRawAuthority();
                if (authority == null || authority.contains("@")) {
                    return Optional.empty();
                }
                host = authority.replaceFirst(":\\d+$", "");
            }
            if (uri.getRawUserInfo() != null) {
                return Optional.empty();
            }
            host = IDN.toASCII(host, IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
            if (host.isEmpty() || host.endsWith(".")) {
                host = host.replaceAll("\\.+$", "");
                if (host.isEmpty()) {
                    return Optional.empty();
                }
            }
            int port = uri.getPort();
            boolean defaultPort = port == -1 || (scheme.equals("http") && port == 80)
                    || (scheme.equals("https") && port == 443);
            String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
            String query = cleanQuery(uri.getRawQuery());
            String out = scheme + "://" + host + (defaultPort ? "" : ":" + port) + path
                    + (query.isEmpty() ? "" : "?" + query);
            return out.length() > MAX_URL ? Optional.empty() : Optional.of(out);
        } catch (URISyntaxException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static String cleanQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            String name = pair.split("=", 2)[0].toLowerCase(Locale.ROOT);
            if (name.startsWith("utm_") || TRACKING.contains(name)) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append('&');
            }
            sb.append(pair);
        }
        return sb.toString();
    }

    /** Khóa của link_previews: SHA-256 hex (64 ký tự) của URL đã chuẩn hóa. */
    public static String hash(String normalizedUrl) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(normalizedUrl.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
