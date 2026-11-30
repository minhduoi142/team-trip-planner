package com.tripplanner.chat.link;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * Chống SSRF cho link preview (docs/sdd-trip-chat.md 4.3). Chỉ http/https, cổng mặc định / 80 / 443, không
 * {@code user:pass@}, và MỌI địa chỉ IP mà DNS trả về phải là IP công cộng. Trả về IP đã kiểm để kết nối thẳng tới đó
 * (không phân giải lại → không bị DNS rebinding). Lớp thuần: phân giải DNS được truyền vào để test.
 */
public final class SafeUrl {

    /** Phân giải tên miền; mặc định {@link InetAddress#getAllByName}. */
    @FunctionalInterface
    public interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    public static final Resolver SYSTEM = InetAddress::getAllByName;

    /** Đích đã kiểm: kết nối tới {@code address}, nhưng Host/SNI vẫn là {@code host}. */
    public record Target(URI uri, String host, int port, boolean https, InetAddress address) {
    }

    public static final class UnsafeUrlException extends Exception {
        public UnsafeUrlException(String message) {
            super(message);
        }
    }

    private SafeUrl() {
    }

    public static Target check(URI uri, Resolver resolver) throws UnsafeUrlException {
        if (uri == null || !uri.isAbsolute()) {
            throw new UnsafeUrlException("URL không tuyệt đối");
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new UnsafeUrlException("Chỉ cho phép http/https");
        }
        if (uri.getRawUserInfo() != null) {
            throw new UnsafeUrlException("Không cho phép user:pass@");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new UnsafeUrlException("Thiếu tên miền");
        }
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        host = host.toLowerCase(Locale.ROOT);
        if (host.equals("localhost") || host.endsWith(".localhost") || host.endsWith(".local")
                || host.endsWith(".internal")) {
            throw new UnsafeUrlException("Tên miền nội bộ");
        }
        boolean https = scheme.equals("https");
        int port = uri.getPort();
        if (port != -1 && port != 80 && port != 443) {
            throw new UnsafeUrlException("Cổng không được phép");
        }
        if (port == -1) {
            port = https ? 443 : 80;
        }
        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(host);
        } catch (UnknownHostException e) {
            throw new UnsafeUrlException("Không phân giải được tên miền");
        }
        if (addresses == null || addresses.length == 0) {
            throw new UnsafeUrlException("Không phân giải được tên miền");
        }
        for (InetAddress a : addresses) {
            if (isBlocked(a)) {
                throw new UnsafeUrlException("Địa chỉ nội bộ / đặc biệt");
            }
        }
        return new Target(uri, host, port, https, addresses[0]);
    }

    /** IP nội bộ hoặc đặc biệt (không được phép tải). */
    public static boolean isBlocked(InetAddress a) {
        if (a.isLoopbackAddress() || a.isAnyLocalAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
                || a.isMulticastAddress()) {
            return true;
        }
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            return blocked4(b, 0);
        }
        if (a instanceof Inet6Address) {
            int b0 = b[0] & 0xFF;
            if ((b0 & 0xFE) == 0xFC) {
                return true;   // fc00::/7 ULA
            }
            if (b0 == 0xFF) {
                return true;   // multicast
            }
            if (allZero(b, 0, 10) && (b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF) {
                return blocked4(b, 12);   // ::ffff:a.b.c.d
            }
            if (allZero(b, 0, 12)) {
                return true;   // ::a.b.c.d (IPv4-compatible, lỗi thời) và ::
            }
            if (b0 == 0x00 && (b[1] & 0xFF) == 0x64 && (b[2] & 0xFF) == 0xFF && (b[3] & 0xFF) == 0x9B) {
                return blocked4(b, 12);   // 64:ff9b::/96 NAT64
            }
            if (b0 == 0x20 && (b[1] & 0xFF) == 0x02) {
                return blocked4(b, 2);   // 2002::/16 6to4
            }
            if (b0 == 0x20 && (b[1] & 0xFF) == 0x01 && b[2] == 0 && b[3] == 0) {
                return true;   // 2001::/32 Teredo
            }
            return (b0 == 0x20 && (b[1] & 0xFF) == 0x01 && (b[2] & 0xFF) == 0x0D && (b[3] & 0xFF) == 0xB8); // doc
        }
        return true;
    }

    private static boolean blocked4(byte[] b, int o) {
        int a0 = b[o] & 0xFF;
        int a1 = b[o + 1] & 0xFF;
        int a2 = b[o + 2] & 0xFF;
        return a0 == 0                                  // 0.0.0.0/8
                || a0 == 10                             // 10/8
                || a0 == 127                            // loopback
                || (a0 == 100 && (a1 & 0xC0) == 64)     // 100.64/10 CGNAT
                || (a0 == 169 && a1 == 254)             // link-local
                || (a0 == 172 && (a1 & 0xF0) == 16)     // 172.16/12
                || (a0 == 192 && a1 == 168)             // 192.168/16
                || (a0 == 192 && a1 == 0 && a2 == 0)    // 192.0.0/24
                || (a0 == 192 && a1 == 0 && a2 == 2)    // TEST-NET-1
                || (a0 == 198 && (a1 & 0xFE) == 18)     // 198.18/15 benchmark
                || (a0 == 198 && a1 == 51 && a2 == 100) // TEST-NET-2
                || (a0 == 203 && a1 == 0 && a2 == 113)  // TEST-NET-3
                || a0 >= 224;                           // multicast, 240/4, broadcast
    }

    private static boolean allZero(byte[] b, int from, int to) {
        for (int i = from; i < to; i++) {
            if (b[i] != 0) {
                return false;
            }
        }
        return true;
    }
}
