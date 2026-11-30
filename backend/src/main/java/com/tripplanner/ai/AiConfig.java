package com.tripplanner.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripplanner.config.AppProperties;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Dựng {@link AiGateway} từ {@code app.ai}: nhà cung cấp nào có key thì dùng, theo thứ tự cấu hình (Groq trước).
 * AI tắt hoặc không có key nào → {@link DisabledAiGateway}.
 */
@Slf4j
@Configuration
public class AiConfig {

    @Bean
    public AiGateway aiGateway(AppProperties properties, RestClient.Builder builder, ObjectMapper objectMapper,
                               Clock clock) {
        AppProperties.Ai ai = properties.ai();
        if (ai == null || !ai.isAvailable()) {
            log.info("AI: tắt (AI_ENABLED=false hoặc chưa có key nhà cung cấp nào)");
            return new DisabledAiGateway();
        }
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(ai.connectTimeoutMs()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofMillis(ai.readTimeoutMs()));
        RestClient http = builder.requestFactory(factory).build();
        List<OpenAiCompatGateway> providers = ai.configuredProviders().stream()
                .map(p -> new OpenAiCompatGateway(http, p, objectMapper))
                .toList();
        List<String> labels = providers.stream().map(OpenAiCompatGateway::label).toList();
        log.info("AI: bật, nhà cung cấp theo thứ tự {}", labels);
        return new FailoverAiGateway(providers, labels, ai.maxConcurrent(), clock);
    }
}
