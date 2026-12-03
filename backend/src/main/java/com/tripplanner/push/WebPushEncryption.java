package com.tripplanner.push;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Mã hoá nội dung Web Push theo RFC 8291 (content coding {@code aes128gcm}, RFC 8188), chỉ dùng JDK: ECDH P-256 →
 * HKDF-SHA-256 (trộn auth secret của trình duyệt) → AES-128-GCM, một record duy nhất. Class thuần, unit test bằng
 * vector mẫu RFC 8291 Appendix A.
 */
public final class WebPushEncryption {

    /** Kích thước record ghi trong header (giá trị mẫu của RFC). */
    static final int RECORD_SIZE = 4096;
    /** Header 86 byte + tag GCM 16 + byte phân cách 1 → nội dung tối đa 3993 byte. */
    public static final int MAX_PLAINTEXT = RECORD_SIZE - 86 - 16 - 1;

    private static final byte[] KEY_INFO = "WebPush: info\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] CEK_INFO = "Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] NONCE_INFO = "Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ECParameterSpec P256 = p256();

    private WebPushEncryption() {
    }

    /**
     * @param uaPublic  khoá {@code p256dh} của trình duyệt: điểm P-256 không nén (65 byte, bắt đầu 0x04)
     * @param authSecret {@code auth} của trình duyệt (16 byte)
     * @return thân request (header + ciphertext) để POST tới endpoint
     */
    public static byte[] encrypt(byte[] plaintext, byte[] uaPublic, byte[] authSecret) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
            KeyPair ephemeral = generator.generateKeyPair();
            byte[] salt = new byte[16];
            RANDOM.nextBytes(salt);
            return encrypt(plaintext, uaPublic, authSecret, (ECPrivateKey) ephemeral.getPrivate(),
                    encodePoint((ECPublicKey) ephemeral.getPublic()), salt);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Không tạo được khoá tạm cho Web Push", e);
        }
    }

    /** Bản xác định (khoá tạm và salt truyền vào) để test với vector mẫu. */
    static byte[] encrypt(byte[] plaintext, byte[] uaPublic, byte[] authSecret, ECPrivateKey asPrivate,
                          byte[] asPublic, byte[] salt) {
        if (plaintext.length > MAX_PLAINTEXT) {
            throw new IllegalArgumentException("Nội dung push quá dài: " + plaintext.length + " byte");
        }
        if (authSecret.length != 16) {
            throw new IllegalArgumentException("auth secret phải dài 16 byte");
        }
        try {
            KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
            agreement.init(asPrivate);
            agreement.doPhase(decodePublicKey(uaPublic), true);
            byte[] ecdhSecret = agreement.generateSecret();

            // HKDF-Extract(auth_secret, ecdh_secret) rồi Expand với key_info → IKM
            byte[] prkKey = hmac(authSecret, ecdhSecret);
            byte[] ikm = hmac(prkKey, concat(KEY_INFO, uaPublic, asPublic, new byte[] {1}));
            // HKDF-Extract(salt, IKM) → CEK (16) và NONCE (12)
            byte[] prk = hmac(salt, ikm);
            byte[] cek = Arrays.copyOf(hmac(prk, concat(CEK_INFO, new byte[] {1})), 16);
            byte[] nonce = Arrays.copyOf(hmac(prk, concat(NONCE_INFO, new byte[] {1})), 12);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(cek, "AES"), new GCMParameterSpec(128, nonce));
            byte[] ciphertext = cipher.doFinal(concat(plaintext, new byte[] {2}));   // 0x02 = record cuối

            ByteBuffer body = ByteBuffer.allocate(16 + 4 + 1 + asPublic.length + ciphertext.length);
            body.put(salt).putInt(RECORD_SIZE).put((byte) asPublic.length).put(asPublic).put(ciphertext);
            return body.array();
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("Không mã hoá được nội dung push: " + e.getMessage(), e);
        }
    }

    // ---------------------------------------------------------------- khoá P-256

    /** Điểm không nén 65 byte → khoá công khai; ném IllegalArgumentException nếu sai định dạng / không nằm trên đường cong. */
    public static ECPublicKey decodePublicKey(byte[] point) {
        if (point == null || point.length != 65 || point[0] != 0x04) {
            throw new IllegalArgumentException("Khoá P-256 phải là điểm không nén 65 byte");
        }
        BigInteger x = new BigInteger(1, Arrays.copyOfRange(point, 1, 33));
        BigInteger y = new BigInteger(1, Arrays.copyOfRange(point, 33, 65));
        if (!onCurve(x, y)) {
            throw new IllegalArgumentException("Điểm không nằm trên đường cong P-256");
        }
        try {
            return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), P256));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("Khoá P-256 không hợp lệ", e);
        }
    }

    public static ECPrivateKey decodePrivateKey(byte[] d) {
        if (d == null || d.length != 32) {
            throw new IllegalArgumentException("Khoá bí mật P-256 phải dài 32 byte");
        }
        try {
            return (ECPrivateKey) KeyFactory.getInstance("EC")
                    .generatePrivate(new ECPrivateKeySpec(new BigInteger(1, d), P256));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("Khoá bí mật P-256 không hợp lệ", e);
        }
    }

    public static byte[] encodePoint(ECPublicKey key) {
        byte[] out = new byte[65];
        out[0] = 0x04;
        copyUnsigned(key.getW().getAffineX(), out, 1);
        copyUnsigned(key.getW().getAffineY(), out, 33);
        return out;
    }

    public static byte[] base64Url(String value) {
        return Base64.getUrlDecoder().decode(value.trim().replace("=", ""));
    }

    public static String base64Url(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    // ---------------------------------------------------------------- helpers

    private static final BigInteger P = new BigInteger(
            "ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16);
    private static final BigInteger A = P.subtract(BigInteger.valueOf(3));
    private static final BigInteger B = new BigInteger(
            "5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16);

    private static boolean onCurve(BigInteger x, BigInteger y) {
        if (x.signum() < 0 || x.compareTo(P) >= 0 || y.signum() < 0 || y.compareTo(P) >= 0) {
            return false;
        }
        BigInteger left = y.modPow(BigInteger.TWO, P);
        BigInteger right = x.modPow(BigInteger.valueOf(3), P).add(A.multiply(x)).add(B).mod(P);
        return left.equals(right);
    }

    private static void copyUnsigned(BigInteger value, byte[] out, int offset) {
        byte[] raw = value.toByteArray();
        int start = raw.length > 32 ? raw.length - 32 : 0;
        int length = raw.length - start;
        System.arraycopy(raw, start, out, offset + 32 - length, length);
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static byte[] concat(byte[]... parts) {
        int length = 0;
        for (byte[] part : parts) {
            length += part.length;
        }
        byte[] out = new byte[length];
        int offset = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, out, offset, part.length);
            offset += part.length;
        }
        return out;
    }

    private static ECParameterSpec p256() {
        try {
            AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
            parameters.init(new ECGenParameterSpec("secp256r1"));
            return parameters.getParameterSpec(ECParameterSpec.class);
        } catch (GeneralSecurityException e) {
            throw new ExceptionInInitializerError(e);
        }
    }
}
