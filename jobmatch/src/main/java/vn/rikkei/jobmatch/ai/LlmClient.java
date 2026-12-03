package vn.rikkei.jobmatch.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vn.rikkei.jobmatch.common.BusinessException;

/** Client gọi API Chat Completions kiểu OpenAI bằng java.net.http. */
@Component
public class LlmClient {

    private static final long MAX_RETRY_AFTER_MS = 3000L;
    private static final long DEFAULT_RETRY_AFTER_MS = 1000L;

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final URI endpointUri;
    private final String apiKey;
    private final String model;
    private final Duration timeout;

    public LlmClient(
            ObjectMapper objectMapper,
            @Value("${llm.base-url}") String baseUrl,
            @Value("${llm.api-key:}") String apiKey,
            @Value("${llm.model}") String model,
            @Value("${llm.timeout-seconds:20}") int timeoutSeconds) {
        this.objectMapper = objectMapper;
        int safeTimeout = Math.max(1, timeoutSeconds);
        this.timeout = Duration.ofSeconds(safeTimeout);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(this.timeout)
                .build();
        String trimmedBase = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        this.endpointUri = URI.create(trimmedBase + "/chat/completions");
        this.apiKey = apiKey == null ? "" : apiKey;
        this.model = model;
    }

    public String chatCompletion(String systemPrompt, String userPrompt) {
        String requestJson = serializeRequest(systemPrompt, userPrompt);
        HttpResponse<String> response = sendWithRateLimitRetry(requestJson);
        if (response.statusCode() != 200) {
            throw unavailable();
        }
        return extractAssistantContent(response.body());
    }

    private String serializeRequest(String systemPrompt, String userPrompt) {
        Map<String, Object> body = Map.of(
                "model", model,
                "temperature", 0.2,
                "response_format", Map.of("type", "json_object"),
                "messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", userPrompt)
                )
        );
        try {
            return objectMapper.writeValueAsString(body);
        } catch (IOException ex) {
            throw unavailable();
        }
    }

    private HttpResponse<String> sendWithRateLimitRetry(String requestJson) {
        HttpResponse<String> response = sendOnce(requestJson);
        if (response.statusCode() != 429) {
            return response;
        }
        sleepBeforeRetry(response.headers().firstValue("Retry-After"));
        return sendOnce(requestJson);
    }

    private HttpResponse<String> sendOnce(String requestJson) {
        HttpRequest request = HttpRequest.newBuilder(endpointUri)
                .timeout(timeout)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestJson, StandardCharsets.UTF_8))
                .build();
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (IOException ex) {
            throw unavailable();
        }
    }

    private void sleepBeforeRetry(Optional<String> retryAfterHeader) {
        long waitMs = DEFAULT_RETRY_AFTER_MS;
        if (retryAfterHeader.isPresent()) {
            try {
                long seconds = Long.parseLong(retryAfterHeader.get().trim());
                waitMs = Math.min(MAX_RETRY_AFTER_MS, Math.max(0L, seconds * 1000L));
            } catch (NumberFormatException ignored) {
                waitMs = DEFAULT_RETRY_AFTER_MS;
            }
        }
        if (waitMs > 0) {
            try {
                Thread.sleep(waitMs);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw unavailable();
            }
        }
    }

    private String extractAssistantContent(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        try {
            JsonNode contentNode = objectMapper.readTree(body)
                    .path("choices").path(0).path("message").path("content");
            return contentNode.isTextual() ? contentNode.asText() : "";
        } catch (IOException ex) {
            return "";
        }
    }

    private BusinessException unavailable() {
        return new BusinessException(HttpStatus.SERVICE_UNAVAILABLE,
                "AI_UNAVAILABLE", "Dịch vụ AI tạm thời không phản hồi");
    }
}
