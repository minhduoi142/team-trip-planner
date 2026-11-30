package com.tripplanner.chat.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SafeUrlTest {

    /** DNS giả: mọi tên miền trả về IP cho trước. */
    private static SafeUrl.Resolver resolvesTo(String... ips) {
        return host -> {
            InetAddress[] out = new InetAddress[ips.length];
            for (int i = 0; i < ips.length; i++) {
                out[i] = InetAddress.getByName(ips[i]);
            }
            return out;
        };
    }

    private static final SafeUrl.Resolver PUBLIC = resolvesTo("93.184.216.34");

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "10.1.2.3", "172.16.0.1", "172.31.255.255", "192.168.1.1", "169.254.169.254",
            "100.64.0.1", "0.0.0.0", "224.0.0.1", "255.255.255.255", "198.18.0.1", "::1", "::", "fc00::1", "fd12::1",
            "fe80::1", "::ffff:127.0.0.1", "::ffff:10.0.0.1", "64:ff9b::a00:1", "2002:a00:1::", "ff02::1"})
    void blocksInternalAddresses(String ip) throws Exception {
        assertThat(SafeUrl.isBlocked(InetAddress.getByName(ip))).as(ip).isTrue();
        assertThatThrownBy(() -> SafeUrl.check(URI.create("https://evil.example/"), resolvesTo(ip)))
                .isInstanceOf(SafeUrl.UnsafeUrlException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"93.184.216.34", "8.8.8.8", "172.32.0.1", "100.128.0.1", "2606:4700::6810:84e5"})
    void allowsPublicAddresses(String ip) throws Exception {
        assertThat(SafeUrl.isBlocked(InetAddress.getByName(ip))).as(ip).isFalse();
    }

    @Test
    void rejectsIfAnyResolvedAddressIsInternal() {
        assertThatThrownBy(() -> SafeUrl.check(URI.create("https://mixed.example/"),
                resolvesTo("93.184.216.34", "10.0.0.5"))).isInstanceOf(SafeUrl.UnsafeUrlException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://example.com/", "file:///etc/passwd", "javascript:alert(1)",
            "https://user:pass@example.com/", "https://example.com:8080/", "https://example.com:22/",
            "http://localhost/", "http://printer.local/", "http://metadata.google.internal/", "/relative"})
    void rejectsBadUrls(String url) {
        assertThatThrownBy(() -> SafeUrl.check(URI.create(url), PUBLIC))
                .isInstanceOf(SafeUrl.UnsafeUrlException.class);
    }

    @Test
    void returnsPinnedAddressAndDefaultPort() throws Exception {
        SafeUrl.Target t = SafeUrl.check(URI.create("https://Example.com/a?b=1"), PUBLIC);
        assertThat(t.host()).isEqualTo("example.com");
        assertThat(t.port()).isEqualTo(443);
        assertThat(t.https()).isTrue();
        assertThat(t.address().getHostAddress()).isEqualTo("93.184.216.34");
        assertThat(SafeUrl.check(URI.create("http://example.com:80/"), PUBLIC).port()).isEqualTo(80);
    }

    @Test
    void unknownHostIsRejected() {
        SafeUrl.Resolver nx = host -> {
            throw new UnknownHostException(host);
        };
        assertThatThrownBy(() -> SafeUrl.check(URI.create("https://nx.example/"), nx))
                .isInstanceOf(SafeUrl.UnsafeUrlException.class);
    }
}
