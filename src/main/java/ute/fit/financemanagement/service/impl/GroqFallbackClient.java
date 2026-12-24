package ute.fit.financemanagement.service.impl;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import ute.fit.financemanagement.exception.ApiException;

/** OpenAI-compatible Groq client. API keys are only read by the Backend. */
@Component
public class GroqFallbackClient {
    private static final String ENDPOINT = "https://api.groq.com/openai/v1/chat/completions";

    private final String apiKey;
    private final String defaultModel;
    private final RestClient restClient;

    @Autowired
    public GroqFallbackClient(
            @Value("${app.groq.api-key:}") String apiKey,
            @Value("${app.groq.model:qwen/qwen3.8-27b}") String model) {
        this(apiKey, model, RestClient.builder().build());
    }

    public GroqFallbackClient(String apiKey, String model, RestClient restClient) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.defaultModel = model == null || model.isBlank() ? "qwen/qwen3.8-27b" : model;
        this.restClient = restClient;
    }

    public boolean isConfigured() {
        return !apiKey.isEmpty();
    }

    public String generate(String systemPrompt, List<Map<String, Object>> userParts,
            Map<String, Object> jsonSchema) {
        return generateWithModel(defaultModel, systemPrompt, userParts, jsonSchema);
    }

    public String generateWithModel(String model, String systemPrompt,
            List<Map<String, Object>> userParts, Map<String, Object> jsonSchema) {
        if (!isConfigured()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Groq chưa được cấu hình.");
        }
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", systemPrompt));
        messages.add(Map.of("role", "user", "content", toOpenAiContent(userParts)));
        Map<String, Object> body = Map.of(
                "model", model,
                "messages", messages,
                "temperature", 0,
                "response_format", Map.of("type", "json_schema", "json_schema",
                        Map.of("name", "finnest_response", "strict", true, "schema", jsonSchema)));
        try {
            Map<String, Object> response = restClient.post().uri(ENDPOINT)
                    .header("Authorization", "Bearer " + apiKey)
                    .body(body)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() { });
            Object choicesValue = response == null ? null : response.get("choices");
            if (choicesValue instanceof List<?> choices && !choices.isEmpty()
                    && choices.getFirst() instanceof Map<?, ?> choice
                    && choice.get("message") instanceof Map<?, ?> message
                    && message.get("content") instanceof String content && !content.isBlank()) {
                return content;
            }
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Groq trả về dữ liệu không hợp lệ.");
        } catch (RestClientException exception) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Không gọi được Groq.");
        }
    }

    private static Object toOpenAiContent(List<Map<String, Object>> parts) {
        List<Map<String, Object>> content = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (Map<String, Object> part : parts) {
            Object textPart = part.get("text");
            if (textPart instanceof String value) text.append(value);
            Object inline = part.get("inlineData");
            if (inline instanceof Map<?, ?> image && image.get("data") instanceof String data) {
                String mime = image.get("mimeType") instanceof String value ? value : "image/jpeg";
                content.add(Map.of("type", "image_url", "image_url",
                        Map.of("url", "data:" + mime + ";base64," + data)));
            }
        }
        if (!text.isEmpty()) content.add(Map.of("type", "text", "text", text.toString()));
        return content;
    }
}
