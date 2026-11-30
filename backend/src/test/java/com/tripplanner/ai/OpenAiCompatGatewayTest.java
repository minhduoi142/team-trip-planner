package com.tripplanner.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripplanner.config.AppProperties;
import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class OpenAiCompatGatewayTest {

    private static final String URL = "https://ai.test/openai/v1/chat/completions";
    private static final AiRequest REQUEST = new AiRequest("test", "hệ thống", "người dùng", "chat_summary",
            Map.of("type", "object"), 1500);

    private MockRestServiceServer server;

    private OpenAiCompatGateway gateway(boolean strict, String reasoningEffort) {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        return new OpenAiCompatGateway(builder.build(), new AppProperties.AiProvider("Groq",
                "https://ai.test/openai/v1/", "key-123", "openai/gpt-oss-120b", strict, reasoningEffort),
                new ObjectMapper());
    }

    private static String ok(String content, String finish) {
        return """
                {"choices":[{"index":0,"message":{"role":"assistant","content":%s},"finish_reason":"%s"}],
                 "usage":{"prompt_tokens":1200,"completion_tokens":300}}"""
                .formatted(content == null ? "null" : new com.fasterxml.jackson.databind.node.TextNode(content).toString(),
                        finish);
    }

    @Test
    void sendsChatCompletionWithJsonSchemaAndParsesContent() {
        OpenAiCompatGateway gateway = gateway(true, "low");
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer key-123"))
                .andExpect(jsonPath("$.model").value("openai/gpt-oss-120b"))
                .andExpect(jsonPath("$.messages[0].role").value("system"))
                .andExpect(jsonPath("$.messages[0].content").value("hệ thống"))
                .andExpect(jsonPath("$.messages[1].role").value("user"))
                .andExpect(jsonPath("$.response_format.type").value("json_schema"))
                .andExpect(jsonPath("$.response_format.json_schema.name").value("chat_summary"))
                .andExpect(jsonPath("$.response_format.json_schema.strict").value(true))
                .andExpect(jsonPath("$.response_format.json_schema.schema.type").value("object"))
                .andExpect(jsonPath("$.max_completion_tokens").value(1500))
                .andExpect(jsonPath("$.reasoning_effort").value("low"))
                .andExpect(jsonPath("$.temperature").doesNotExist())
                .andRespond(withSuccess(ok("{\"overview\":\"ok\"}", "stop"), MediaType.APPLICATION_JSON));

        AiResult result = gateway.generateJson(REQUEST);

        assertThat(result.json()).isEqualTo("{\"overview\":\"ok\"}");
        assertThat(result.providerLabel()).isEqualTo("Groq");
        assertThat(result.usage()).isEqualTo(new AiUsage(1200, 300));
        server.verify();
    }

    @Test
    void omitsReasoningEffortWhenBlankAndSendsNonStrict() {
        OpenAiCompatGateway gateway = gateway(false, "");
        server.expect(requestTo(URL))
                .andExpect(jsonPath("$.reasoning_effort").doesNotExist())
                .andExpect(jsonPath("$.response_format.json_schema.strict").value(false))
                .andRespond(withSuccess(ok("{}", "stop"), MediaType.APPLICATION_JSON));
        gateway.generateJson(REQUEST);
        server.verify();
    }

    @Test
    void contentFilterIsBlocked() {
        OpenAiCompatGateway gateway = gateway(true, "low");
        server.expect(requestTo(URL)).andRespond(withSuccess(ok(null, "content_filter"), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> gateway.generateJson(REQUEST)).isInstanceOf(AiBlockedException.class);
    }

    @Test
    void truncatedOutputIsNotRetryable() {
        OpenAiCompatGateway gateway = gateway(true, "low");
        server.expect(requestTo(URL)).andRespond(withSuccess(ok("{\"overv", "length"), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> gateway.generateJson(REQUEST))
                .isInstanceOfSatisfying(AiUnavailableException.class, e -> assertThat(e.isRetryable()).isFalse());
    }

    @Test
    void rateLimitIsRetryableWithRetryAfter() {
        OpenAiCompatGateway gateway = gateway(true, "low");
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.RETRY_AFTER, "7.2");
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).headers(headers)
                .body("{\"error\":{\"code\":\"rate_limit_exceeded\"}}"));
        assertThatThrownBy(() -> gateway.generateJson(REQUEST))
                .isInstanceOfSatisfying(AiUnavailableException.class, e -> {
                    assertThat(e.isRetryable()).isTrue();
                    assertThat(e.getRetryAfterSeconds()).isEqualTo(8L);
                });
    }

    @Test
    void serverErrorIsRetryableButAuthErrorIsNot() {
        OpenAiCompatGateway gateway = gateway(true, "low");
        server.expect(requestTo(URL)).andRespond(withServerError());
        assertThatThrownBy(() -> gateway.generateJson(REQUEST))
                .isInstanceOfSatisfying(AiUnavailableException.class, e -> assertThat(e.isRetryable()).isTrue());

        OpenAiCompatGateway other = gateway(true, "low");
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                .body("{\"error\":{\"code\":\"invalid_api_key\",\"message\":\"bí mật\"}}"));
        assertThatThrownBy(() -> other.generateJson(REQUEST))
                .isInstanceOfSatisfying(AiUnavailableException.class, e -> assertThat(e.isRetryable()).isFalse());
    }

    @Test
    void networkErrorIsRetryable() {
        OpenAiCompatGateway gateway = gateway(true, "low");
        server.expect(requestTo(URL)).andRespond(request -> {
            throw new IOException("timeout");
        });
        assertThatThrownBy(() -> gateway.generateJson(REQUEST))
                .isInstanceOfSatisfying(AiUnavailableException.class, e -> assertThat(e.isRetryable()).isTrue());
    }

    @Test
    void retryAfterParsing() {
        assertThat(OpenAiCompatGateway.retryAfter(null)).isEqualTo(60);
        assertThat(OpenAiCompatGateway.retryAfter("abc")).isEqualTo(60);
        assertThat(OpenAiCompatGateway.retryAfter("2")).isEqualTo(2);
        assertThat(OpenAiCompatGateway.retryAfter("999999")).isEqualTo(3600);
    }
}
