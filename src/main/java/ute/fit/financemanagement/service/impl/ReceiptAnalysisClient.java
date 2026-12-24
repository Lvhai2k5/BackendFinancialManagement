package ute.fit.financemanagement.service.impl;

import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import ute.fit.financemanagement.service.GeminiClient;

/** Sends OCR text to Groq first and falls back to Gemini when Groq is unavailable. */
@Component
public class ReceiptAnalysisClient {
    private final GroqFallbackClient groq;
    private final GeminiClient gemini;
    private final String model;

    public ReceiptAnalysisClient(GroqFallbackClient groq, GeminiClient gemini,
            @Value("${app.groq.receipt-model:${app.groq.model:qwen/qwen3.8-27b}}") String model) {
        this.groq = groq;
        this.gemini = gemini;
        this.model = model;
    }

    public String generateJson(String prompt, String userText, Map<String, Object> schema) {
        if (groq.isConfigured()) {
            try {
                return groq.generateWithModel(model, prompt, List.of(Map.of("text", userText)), schema);
            } catch (RuntimeException ignored) {
                // OCR text and deterministic amount extraction remain available when AI is down.
            }
        }
        return gemini.generateJson(prompt, userText, schema);
    }
}
