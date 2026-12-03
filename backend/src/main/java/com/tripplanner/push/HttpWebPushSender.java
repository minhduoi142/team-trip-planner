package com.tripplanner.push;

import com.tripplanner.config.AppProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Web Push qua HTTP (RFC 8030 + VAPID RFC 8292 + mã hoá RFC 8291). Không theo redirect; endpoint được kiểm lại bằng
 * {@link PushEndpointPolicy} ngay trước khi gửi. Không log endpoint đầy đủ.
 */
@Slf4j
@Component
public class HttpWebPushSender implements WebPushSender {

    private static final Pattern TOPIC = Pattern.compile("[A-Za-z0-9_-]{1,32}");

    private final VapidKeys keys;
    private final VapidSigner signer;
    private final PushEndpointPolicy policy;
    private final RestClient http;

    public HttpWebPushSender(VapidKeys keys, AppProperties properties, RestClient.Builder builder, Clock clock) {
        AppProperties.Push push = properties.push();
        this.keys = keys;
        // Apple từ chối JWT thiếu "sub": biến môi trường để trống thì dùng địa chỉ web
        String subject = push.vapidSubject() == null || push.vapidSubject().isBlank() ? properties.frontendUrl()
                : push.vapidSubject();
        this.signer = keys.available() ? new VapidSigner(keys.privateKey(), subject, clock) : null;
        this.policy = new PushEndpointPolicy(push.allowedHosts());
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(push.connectTimeoutMs()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofMillis(push.readTimeoutMs()));
        this.http = builder.clone().requestFactory(factory).build();
    }

    @Override
    public Result send(Message message) {
        if (signer == null) {
            return Result.of(Outcome.REJECTED, 0);
        }
        URI uri = policy.check(message.endpoint()).orElse(null);
        if (uri == null) {
            log.warn("Bỏ qua push tới host không được phép");
            return Result.of(Outcome.REJECTED, 0);
        }
        byte[] body;
        try {
            body = WebPushEncryption.encrypt(message.payload(),
                    WebPushEncryption.base64Url(message.p256dh()), WebPushEncryption.base64Url(message.authSecret()));
        } catch (IllegalArgumentException e) {
            log.warn("Không mã hoá được push ({}), bỏ thiết bị này", e.getMessage());
            return Result.of(Outcome.GONE, 0);
        }
        String vapid = "vapid t=" + signer.token(VapidSigner.audienceOf(uri)) + ", k=" + keys.publicKeyBase64();
        try {
            return http.post().uri(uri)
                    .header(HttpHeaders.AUTHORIZATION, vapid)
                    .header(HttpHeaders.CONTENT_ENCODING, "aes128gcm")
                    .header(HttpHeaders.CONTENT_TYPE, "application/octet-stream")
                    .header("TTL", String.valueOf(Math.max(0, message.ttlSeconds())))
                    .header("Urgency", message.urgency() == null ? "normal" : message.urgency())
                    .headers(h -> {
                        if (message.topic() != null && TOPIC.matcher(message.topic()).matches()) {
                            h.set("Topic", message.topic());
                        }
                    })
                    .body(body)
                    .exchange((req, res) -> classify(res.getStatusCode().value(),
                            res.getHeaders().getFirst(HttpHeaders.RETRY_AFTER), uri.getHost()), true);
        } catch (RestClientException e) {
            log.warn("Gửi push tới {} lỗi mạng: {}", uri.getHost(), e.getMessage());
            return Result.of(Outcome.RETRY, 0);
        }
    }

    static Result classify(int status, String retryAfter, String host) {
        if (status == 201 || status == 202 || status == 200) {
            return Result.of(Outcome.DELIVERED, status);
        }
        if (status == 404 || status == 410) {
            return Result.of(Outcome.GONE, status);
        }
        if (status == 429 || status >= 500) {
            return new Result(Outcome.RETRY, status, parseRetryAfter(retryAfter));
        }
        log.error("Dịch vụ đẩy {} từ chối push: HTTP {}", host, status);
        return Result.of(Outcome.REJECTED, status);
    }

    private static Long parseRetryAfter(String value) {
        if (value == null) {
            return null;
        }
        try {
            long seconds = Long.parseLong(value.trim());
            return seconds < 0 ? null : Math.min(seconds, 3600);
        } catch (NumberFormatException e) {
            return null;   // dạng ngày HTTP: bỏ qua, dùng lịch thử lại mặc định
        }
    }
}
