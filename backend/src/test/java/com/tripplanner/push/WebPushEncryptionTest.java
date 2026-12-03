package com.tripplanner.push;

import static com.tripplanner.push.WebPushEncryption.base64Url;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

/** Vector mẫu RFC 8291 Appendix A. */
class WebPushEncryptionTest {

    private static final String PLAINTEXT = "V2hlbiBJIGdyb3cgdXAsIEkgd2FudCB0byBiZSBhIHdhdGVybWVsb24";
    private static final String AS_PUBLIC =
            "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
    private static final String AS_PRIVATE = "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw";
    private static final String UA_PUBLIC =
            "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
    private static final String UA_PRIVATE = "q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94";
    private static final String SALT = "DGv6ra1nlYgDCS1FRnbzlw";
    private static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";
    private static final String HEADER = "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3v"
            + "CYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
    private static final String CIPHERTEXT =
            "8pfeW0KbunFT06SuDKoJH9Ql87S1QUrdirN6GcG7sFz1y1sqLgVi1VhjVkHsUoEsbI_0LpXMuGvnzQ";

    @Test
    void matchesRfc8291Example() {
        byte[] body = WebPushEncryption.encrypt(base64Url(PLAINTEXT), base64Url(UA_PUBLIC), base64Url(AUTH),
                WebPushEncryption.decodePrivateKey(base64Url(AS_PRIVATE)), base64Url(AS_PUBLIC), base64Url(SALT));

        assertThat(base64Url(Arrays.copyOfRange(body, 0, 86))).isEqualTo(HEADER);
        assertThat(base64Url(Arrays.copyOfRange(body, 86, body.length))).isEqualTo(CIPHERTEXT);
    }

    @Test
    void randomKeysRoundTripWithTheReceiversPrivateKey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair receiver = generator.generateKeyPair();
        byte[] uaPublic = WebPushEncryption.encodePoint((ECPublicKey) receiver.getPublic());
        byte[] auth = new byte[16];
        Arrays.fill(auth, (byte) 7);
        byte[] message = "{\"title\":\"Còn 5 ngày · Đà Lạt 🎒\"}".getBytes(StandardCharsets.UTF_8);

        byte[] body = WebPushEncryption.encrypt(message, uaPublic, auth);

        assertThat(decrypt(body, (ECPrivateKey) receiver.getPrivate(), uaPublic, auth)).isEqualTo(message);
    }

    @Test
    void rfcReceiverKeyDecryptsTheRfcMessage() throws Exception {
        byte[] body = WebPushEncryption.encrypt(base64Url(PLAINTEXT), base64Url(UA_PUBLIC), base64Url(AUTH),
                WebPushEncryption.decodePrivateKey(base64Url(AS_PRIVATE)), base64Url(AS_PUBLIC), base64Url(SALT));
        assertThat(new String(decrypt(body, WebPushEncryption.decodePrivateKey(base64Url(UA_PRIVATE)),
                base64Url(UA_PUBLIC), base64Url(AUTH)), StandardCharsets.UTF_8))
                .isEqualTo("When I grow up, I want to be a watermelon");
    }

    @Test
    void rejectsBadKeysAndOversizedPayloads() {
        byte[] auth = new byte[16];
        assertThatThrownBy(() -> WebPushEncryption.decodePublicKey(new byte[65]))
                .isInstanceOf(IllegalArgumentException.class);
        byte[] offCurve = base64Url(UA_PUBLIC);
        offCurve[64] ^= 1;
        assertThatThrownBy(() -> WebPushEncryption.decodePublicKey(offCurve))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WebPushEncryption.encrypt(new byte[WebPushEncryption.MAX_PLAINTEXT + 1],
                base64Url(UA_PUBLIC), auth)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WebPushEncryption.encrypt(new byte[10], base64Url(UA_PUBLIC), new byte[8]))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** Phía trình duyệt (RFC 8291 §3.4), viết lại độc lập để kiểm chiều ngược. */
    private static byte[] decrypt(byte[] body, ECPrivateKey uaPrivate, byte[] uaPublic, byte[] auth)
            throws Exception {
        byte[] salt = Arrays.copyOfRange(body, 0, 16);
        int idLength = body[20] & 0xff;
        byte[] asPublic = Arrays.copyOfRange(body, 21, 21 + idLength);
        byte[] ciphertext = Arrays.copyOfRange(body, 21 + idLength, body.length);

        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(uaPrivate);
        agreement.doPhase(WebPushEncryption.decodePublicKey(asPublic), true);
        byte[] ecdh = agreement.generateSecret();
        byte[] ikm = hmac(hmac(auth, ecdh), concat("WebPush: info\0".getBytes(StandardCharsets.US_ASCII), uaPublic,
                asPublic, new byte[] {1}));
        byte[] prk = hmac(salt, ikm);
        byte[] cek = Arrays.copyOf(hmac(prk, concat("Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII),
                new byte[] {1})), 16);
        byte[] nonce = Arrays.copyOf(hmac(prk, concat("Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII),
                new byte[] {1})), 12);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(cek, "AES"), new GCMParameterSpec(128, nonce));
        byte[] padded = cipher.doFinal(ciphertext);
        assertThat(padded[padded.length - 1]).isEqualTo((byte) 2);
        return Arrays.copyOf(padded, padded.length - 1);
    }

    private static byte[] hmac(byte[] key, byte[] data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static byte[] concat(byte[]... parts) {
        int length = Arrays.stream(parts).mapToInt(p -> p.length).sum();
        byte[] out = new byte[length];
        int offset = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, out, offset, part.length);
            offset += part.length;
        }
        return out;
    }
}
