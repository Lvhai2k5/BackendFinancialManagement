package ute.fit.financemanagement.service.impl;

import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import ute.fit.financemanagement.exception.ApiException;
import ute.fit.financemanagement.service.GeminiClient;

/** Ưu tiên model Groq phù hợp cho văn bản hóa đơn, giữ luồng AI dự phòng hiện có. */
@Component
public class ReceiptAnalysisClient {
    private final GroqFallbackClient groq;
    private final GeminiClient fallback;
    private final String model;

    public ReceiptAnalysisClient(GroqFallbackClient groq, GeminiClient fallback,
            @Value("${app.groq.receipt-model:openai/gpt-oss-20b}") String model) {
        this.groq = groq;
        this.fallback = fallback;
        this.model = model;
    }

    String generateJson(String prompt, String text, Map<String, Object> schema) {
        if (groq.isConfigured()) {
            try {
                return groq.generateWithModel(model, prompt, List.of(Map.of("text", text)), schema);
            } catch (ApiException ignored) {
                // Dùng luồng AI dự phòng; không ghi nội dung hóa đơn vào log.
            }
        }
        return fallback.generateJson(prompt, text, schema);
    }
}
