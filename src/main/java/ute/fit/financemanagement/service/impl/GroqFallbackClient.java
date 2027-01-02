package ute.fit.financemanagement.service.impl;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;
import ute.fit.financemanagement.exception.ApiException;

/** Dịch vụ dự phòng; chỉ gọi khi có GROQ_API_KEY và Gemini tạm thời không khả dụng. */
@Component
public class GroqFallbackClient {
    private static final Logger log = LoggerFactory.getLogger(GroqFallbackClient.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final String apiKey;
    private final String model;
    private final RestClient client;

    @Autowired
    public GroqFallbackClient(@Value("${app.groq.api-key:}") String apiKey,
                              @Value("${app.groq.model:qwen/qwen3.8-27b}") String model,
                              @Value("${app.groq.timeout-seconds:15}") int timeoutSeconds) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model;
        var factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    boolean isConfigured() {
        return !apiKey.isEmpty();
    }

    GroqFallbackClient(String apiKey, String model, RestClient client) {
        this.apiKey = apiKey;
        this.model = model;
        this.client = client;
    }

    String generate(String systemPrompt, List<Map<String, Object>> userParts, Map<String, Object> schema) {
        return generateWithModel(model, systemPrompt, userParts, schema);
    }

    String generateWithModel(String selectedModel, String systemPrompt, List<Map<String, Object>> userParts,
                             Map<String, Object> schema) {
        List<Map<String, Object>> content = userParts.stream().map(part -> {
            if (part.containsKey("text")) {
                return Map.<String, Object>of("type", "text", "text", part.get("text"));
            }
            @SuppressWarnings("unchecked")
            Map<String, String> image = (Map<String, String>) part.get("inlineData");
            return Map.<String, Object>of("type", "image_url", "image_url", Map.of("url",
                    "data:" + image.get("mimeType") + ";base64," + image.get("data")));
        }).toList();
        var body = Map.of("model", selectedModel, "temperature", 0,
                "messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", content)),
                "response_format", Map.of("type", "json_schema", "json_schema", Map.of(
                        "name", "recognition_result", "strict", true, "schema", toJsonSchema(schema))));
        try {
            Map<String, Object> response = client.post().uri("https://api.groq.com/openai/v1/chat/completions")
                    .headers(headers -> headers.setBearerAuth(apiKey)).body(body).retrieve()
                    .body(new ParameterizedTypeReference<>() { });
            @SuppressWarnings("unchecked")
            var choices = (List<Map<String, Object>>) response.get("choices");
            @SuppressWarnings("unchecked")
            var message = (Map<String, Object>) choices.get(0).get("message");
            Object text = message.get("content");
            if (text instanceof String result && JSON.readTree(result).isObject()) {
                return result;
            }
        } catch (RuntimeException e) {
            log.warn("Groq {} không xử lý được yêu cầu ({})", selectedModel, e.getClass().getSimpleName());
        }
        throw new ApiException(HttpStatus.BAD_GATEWAY,
                "Dịch vụ nhận diện tạm thời không khả dụng, vui lòng thử lại hoặc nhập thủ công.");
    }

    private static Map<String, Object> toJsonSchema(Map<String, Object> schema) {
        Map<String, Object> converted = new HashMap<>();
        for (var entry : schema.entrySet()) {
            switch (entry.getKey()) {
                case "nullable" -> { }
                case "type" -> {
                    String type = entry.getValue().toString().toLowerCase(Locale.ROOT);
                    converted.put("type", Boolean.TRUE.equals(schema.get("nullable")) ? List.of(type, "null") : type);
                    if ("object".equals(type)) {
                        converted.put("additionalProperties", false);
                    }
                }
                case "properties" -> {
                    @SuppressWarnings("unchecked")
                    Map<String, Map<String, Object>> properties = (Map<String, Map<String, Object>>) entry.getValue();
                    Map<String, Object> convertedProperties = new HashMap<>();
                    properties.forEach((key, value) -> convertedProperties.put(key, toJsonSchema(value)));
                    converted.put("properties", convertedProperties);
                    converted.put("required", List.copyOf(properties.keySet()));
                }
                case "items" -> {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> itemSchema = (Map<String, Object>) entry.getValue();
                    converted.put("items", toJsonSchema(itemSchema));
                }
                case "required" -> { }
                default -> converted.put(entry.getKey(), entry.getValue());
            }
        }
        return converted;
    }
}
