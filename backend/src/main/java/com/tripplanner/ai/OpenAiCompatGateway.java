package com.tripplanner.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripplanner.config.AppProperties;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Gọi một nhà cung cấp theo chuẩn OpenAI Chat Completions (Groq, Cloudflare Workers AI…), yêu cầu output JSON theo
 * schema (docs/sdd-chat-summary.md 3.3–3.4). Không ghi nội dung request/response vào log.
 */
@Slf4j
public class OpenAiCompatGateway implements AiGateway {

    static final long DEFAULT_RETRY_AFTER_SECONDS = 60;
    static final long MAX_RETRY_AFTER_SECONDS = 3600;

    private final RestClient http;
    private final AppProperties.AiProvider provider;
    private final ObjectMapper objectMapper;

    public OpenAiCompatGateway(RestClient http, AppProperties.AiProvider provider, ObjectMapper objectMapper) {
        this.http = http;
        this.provider = provider;
        this.objectMapper = objectMapper;
    }

    public String label() {
        return provider.label();
    }

    @Override
    public AiResult generateJson(AiRequest request) {
        String url = trimSlash(provider.baseUrl()) + "/chat/completions";
        try {
            return http.post()
                    .uri(url)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + provider.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body(request))
                    .exchange((req, res) -> {
                        int status = res.getStatusCode().value();
                        if (status == 429) {
                            long retryAfter = retryAfter(res.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
                            log.warn("AI {}: hết lượt (429), nghỉ {} giây", label(), retryAfter);
                            throw AiUnavailableException.rateLimited(label() + " hết lượt", retryAfter);
                        }
                        if (status >= 500) {
                            log.warn("AI {}: HTTP {}", label(), status);
                            throw new AiUnavailableException(label() + " lỗi HTTP " + status, true);
                        }
                        if (status >= 400) {
                            log.error("AI {}: HTTP {} ({}), kiểm tra key/model/schema", label(), status,
                                    errorCode(res.getBody()));
                            throw new AiUnavailableException(label() + " từ chối request HTTP " + status, false);
                        }
                        return parse(objectMapper.readTree(res.getBody()));
                    });
        } catch (AiUnavailableException | AiBlockedException e) {
            throw e;
        } catch (RestClientException e) {
            // Timeout, mất mạng, body hỏng
            log.warn("AI {}: không gọi được ({})", label(), e.getClass().getSimpleName());
            throw new AiUnavailableException(label() + " không phản hồi", true, e);
        }
    }

    Map<String, Object> body(AiRequest request) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("name", request.schemaName());
        schema.put("strict", provider.strictSchema());
        schema.put("schema", request.jsonSchema());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", provider.model());
        body.put("messages", List.of(
                Map.of("role", "system", "content", request.systemPrompt()),
                Map.of("role", "user", "content", request.userText())));
        body.put("response_format", Map.of("type", "json_schema", "json_schema", schema));
        body.put("max_completion_tokens", request.maxOutputTokens());
        if (StringUtils.hasText(provider.reasoningEffort())) {
            body.put("reasoning_effort", provider.reasoningEffort().trim());
        }
        return body;
    }

    AiResult parse(JsonNode root) {
        JsonNode choice = root.path("choices").path(0);
        String finish = choice.path("finish_reason").asText("");
        if ("content_filter".equals(finish)) {
            throw new AiBlockedException(label() + " chặn nội dung");
        }
        if (!finish.isEmpty() && !"stop".equals(finish)) {
            log.warn("AI {}: finish_reason={}", label(), finish);
            throw new AiUnavailableException(label() + " trả lời dở (" + finish + ")", false);
        }
        JsonNode content = choice.path("message").path("content");
        if (!content.isTextual() || content.asText().isBlank()) {
            log.warn("AI {}: không có nội dung trả lời", label());
            throw new AiUnavailableException(label() + " không trả nội dung", false);
        }
        JsonNode usage = root.path("usage");
        return new AiResult(content.asText(), label(),
                new AiUsage(usage.path("prompt_tokens").asInt(0), usage.path("completion_tokens").asInt(0)));
    }

    /** Chỉ lấy mã lỗi ngắn để log, không ghi cả body. */
    private String errorCode(InputStream body) {
        try {
            JsonNode error = objectMapper.readTree(body).path("error");
            String code = error.path("code").asText("");
            return code.isEmpty() ? error.path("type").asText("không rõ") : code;
        } catch (IOException | RuntimeException e) {
            return "không đọc được";
        }
    }

    static long retryAfter(String header) {
        if (header != null) {
            try {
                long seconds = (long) Math.ceil(Double.parseDouble(header.trim()));
                if (seconds > 0) {
                    return Math.min(seconds, MAX_RETRY_AFTER_SECONDS);
                }
            } catch (NumberFormatException ignored) {
                // dạng ngày HTTP: dùng mặc định
            }
        }
        return DEFAULT_RETRY_AFTER_SECONDS;
    }

    private static String trimSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
