package com.tripplanner.push;

import static com.tripplanner.push.WebPushEncryption.base64Url;
import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class VapidSignerTest {

    static final String PUBLIC_KEY =
            "BJbsapK-fnndOJ6LsIAKsGaa2D45Y7Z8aGxhOdNu4X35G_6ndROw6Qm0fo43onDAKl9f0fvL7fhSQwu8lLHaas0";
    static final String PRIVATE_KEY = "OVZtYZgsu3HltMnwqsFQX4t90Qv9FbpgWEDwIYXQ4hc";

    @Test
    void signsEs256TokenForTheEndpointOrigin() throws Exception {
        Instant now = Instant.parse("2026-12-04T01:00:00Z");
        VapidSigner signer = new VapidSigner(WebPushEncryption.decodePrivateKey(base64Url(PRIVATE_KEY)),
                "mailto:admin@example.com", Clock.fixed(now, ZoneOffset.UTC));
        String aud = VapidSigner.audienceOf(URI.create("https://fcm.googleapis.com/fcm/send/abc"));
        assertThat(aud).isEqualTo("https://fcm.googleapis.com");

        SignedJWT jwt = SignedJWT.parse(signer.token(aud));

        assertThat(jwt.getHeader().getAlgorithm().getName()).isEqualTo("ES256");
        assertThat(jwt.verify(new ECDSAVerifier(WebPushEncryption.decodePublicKey(base64Url(PUBLIC_KEY))))).isTrue();
        assertThat(jwt.getJWTClaimsSet().getAudience()).containsExactly(aud);
        assertThat(jwt.getJWTClaimsSet().getSubject()).isEqualTo("mailto:admin@example.com");
        Duration lifetime = Duration.between(now, jwt.getJWTClaimsSet().getExpirationTime().toInstant());
        assertThat(lifetime).isPositive().isLessThanOrEqualTo(Duration.ofHours(24));
        assertThat(signer.token(aud)).isEqualTo(jwt.serialize());   // cache theo aud
    }

    @Test
    void keyPairCheckDetectsMismatch() throws Exception {
        var good = WebPushEncryption.decodePublicKey(base64Url(PUBLIC_KEY));
        var priv = WebPushEncryption.decodePrivateKey(base64Url(PRIVATE_KEY));
        assertThat(VapidKeys.matches(priv, good)).isTrue();
        var other = WebPushEncryption.decodePublicKey(base64Url(
                "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8"));
        assertThat(VapidKeys.matches(priv, other)).isFalse();
    }
}
