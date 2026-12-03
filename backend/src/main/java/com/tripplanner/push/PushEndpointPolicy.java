package com.tripplanner.push;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Chặn SSRF (docs/sdd-pwa-push.md §6.2): endpoint do trình duyệt gửi lên, backend sẽ POST tới đó, nên chỉ chấp nhận
 * {@code https} tới đúng host của dịch vụ đẩy (khớp chính xác, hoặc {@code *.domain} = đúng 1 nhãn con). Không userinfo,
 * chỉ cổng 443, không IP. Class thuần, có unit test.
 */
public final class PushEndpointPolicy {

    public static final int MAX_LENGTH = 1024;

    private final List<String> allowedHosts;

    public PushEndpointPolicy(List<String> allowedHosts) {
        this.allowedHosts = allowedHosts.stream().map(h -> h.trim().toLowerCase(Locale.ROOT))
                .filter(h -> !h.isEmpty()).toList();
    }

    /** @return URI đã kiểm nếu được phép gửi tới */
    public Optional<URI> check(String endpoint) {
        if (endpoint == null || endpoint.isBlank() || endpoint.length() > MAX_LENGTH) {
            return Optional.empty();
        }
        URI uri;
        try {
            uri = new URI(endpoint.trim());
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null || uri.getHost() == null
                || (uri.getPort() != -1 && uri.getPort() != 443) || uri.getRawFragment() != null) {
            return Optional.empty();
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (host.startsWith("[") || host.matches("[0-9.]+")) {   // IPv6 / IPv4 literal
            return Optional.empty();
        }
        return allowedHosts.stream().anyMatch(rule -> matches(rule, host)) ? Optional.of(uri) : Optional.empty();
    }

    static boolean matches(String rule, String host) {
        if (rule.startsWith("*.")) {
            String suffix = rule.substring(1);   // ".push.apple.com"
            if (!host.endsWith(suffix)) {
                return false;
            }
            String label = host.substring(0, host.length() - suffix.length());
            return !label.isEmpty() && !label.contains(".");
        }
        return rule.equals(host);
    }
}
