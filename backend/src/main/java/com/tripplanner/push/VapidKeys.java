package com.tripplanner.push;

import com.tripplanner.config.AppProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Cặp khoá VAPID của server (docs/sdd-pwa-push.md §5.11). Đọc 1 lần lúc khởi động; khoá sai định dạng hoặc 2 khoá
 * không khớp nhau → log lỗi và coi như chưa cấu hình (FE ẩn nút bật thông báo), không làm sập app.
 */
@Slf4j
@Component
public class VapidKeys {

    private final boolean available;
    private final String publicKeyBase64;
    private final ECPublicKey publicKey;
    private final ECPrivateKey privateKey;

    public VapidKeys(AppProperties properties) {
        AppProperties.Push push = properties.push();
        String pub = null;
        ECPublicKey publicK = null;
        ECPrivateKey privateK = null;
        if (push != null && push.isConfigured()) {
            try {
                byte[] point = WebPushEncryption.base64Url(push.vapidPublicKey());
                publicK = WebPushEncryption.decodePublicKey(point);
                privateK = WebPushEncryption.decodePrivateKey(WebPushEncryption.base64Url(push.vapidPrivateKey()));
                if (!matches(privateK, publicK)) {
                    throw new IllegalArgumentException("PUSH_VAPID_PUBLIC_KEY và PUSH_VAPID_PRIVATE_KEY không cùng cặp");
                }
                pub = WebPushEncryption.base64Url(point);
            } catch (IllegalArgumentException e) {
                log.error("Khoá VAPID không hợp lệ, tắt thông báo đẩy: {}", e.getMessage());
                publicK = null;
                privateK = null;
            }
        }
        this.available = publicK != null;
        this.publicKeyBase64 = pub;
        this.publicKey = publicK;
        this.privateKey = privateK;
    }

    /** Có cặp khoá hợp lệ (và PUSH_ENABLED=true). */
    public boolean available() {
        return available;
    }

    /** base64url của điểm công khai 65 byte: FE truyền vào {@code applicationServerKey}. */
    public String publicKeyBase64() {
        return publicKeyBase64;
    }

    public ECPublicKey publicKey() {
        return publicKey;
    }

    public ECPrivateKey privateKey() {
        return privateKey;
    }

    /** Ký thử rồi kiểm bằng khoá công khai: 2 khoá cùng cặp thì chữ ký hợp lệ. */
    static boolean matches(ECPrivateKey privateKey, ECPublicKey publicKey) {
        try {
            byte[] probe = "vapid-key-check".getBytes(StandardCharsets.US_ASCII);
            Signature signer = Signature.getInstance("SHA256withECDSA");
            signer.initSign(privateKey);
            signer.update(probe);
            byte[] signature = signer.sign();
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(publicKey);
            verifier.update(probe);
            return verifier.verify(signature);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }
}
