package com.tripplanner.push;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.URI;
import java.security.interfaces.ECPrivateKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JWT VAPID (RFC 8292): ES256, {@code aud} = origin của endpoint, {@code exp} ≤ 24 giờ, {@code sub} = liên hệ. Cache
 * theo {@code aud} để không ký lại mỗi push. Ký bằng Nimbus có sẵn (không thêm thư viện).
 */
public class VapidSigner {

    static final Duration LIFETIME = Duration.ofHours(12);
    /** Ký lại khi token còn dưới khoảng này. */
    static final Duration REFRESH_BEFORE = Duration.ofHours(11);

    private final ECPrivateKey privateKey;
    private final String subject;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(String token, Instant expiresAt) {
    }

    public VapidSigner(ECPrivateKey privateKey, String subject, Clock clock) {
        this.privateKey = privateKey;
        this.subject = subject;
        this.clock = clock;
    }

    /** {@code scheme://host[:port]} của endpoint. */
    public static String audienceOf(URI endpoint) {
        int port = endpoint.getPort();
        return endpoint.getScheme() + "://" + endpoint.getHost() + (port > 0 ? ":" + port : "");
    }

    public String token(String audience) {
        Instant now = clock.instant();
        Cached cached = cache.get(audience);
        if (cached != null && now.isBefore(cached.expiresAt().minus(LIFETIME.minus(REFRESH_BEFORE)))) {
            return cached.token();
        }
        Instant expiresAt = now.plus(LIFETIME);
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .audience(audience)
                .expirationTime(Date.from(expiresAt));
        if (subject != null && !subject.isBlank()) {
            claims.subject(subject);
        }
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).type(JOSEObjectType.JWT).build(),
                claims.build());
        try {
            jwt.sign(new ECDSASigner(privateKey));
        } catch (JOSEException e) {
            throw new IllegalStateException("Không ký được JWT VAPID", e);
        }
        String token = jwt.serialize();
        cache.put(audience, new Cached(token, expiresAt));
        return token;
    }
}
