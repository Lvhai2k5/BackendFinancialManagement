package ute.fit.financemanagement.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class AiFallbackTest {
    private static final Map<String, Object> SCHEMA = Map.of("type", "OBJECT");

    @Test
    void receiptUsesConfiguredGroqModelAndFallsBackWhenUnavailable() {
        GroqFallbackClient groq = mock(GroqFallbackClient.class);
        var fallback = mock(ute.fit.financemanagement.service.GeminiClient.class);
        var client = new ReceiptAnalysisClient(groq, fallback, "receipt-model");
        when(groq.isConfigured()).thenReturn(true);
        when(groq.generateWithModel(eq("receipt-model"), eq("prompt"), any(), eq(SCHEMA)))
                .thenReturn("{\"amount\":50000}")
                .thenThrow(new ute.fit.financemanagement.exception.ApiException(HttpStatus.BAD_GATEWAY, "unavailable"));
        when(fallback.generateJson("prompt", "receipt", SCHEMA)).thenReturn("{}");
        assertThat(client.generateJson("prompt", "receipt", SCHEMA)).isEqualTo("{\"amount\":50000}");
        assertThat(client.generateJson("prompt", "receipt", SCHEMA)).isEqualTo("{}");
        verify(fallback).generateJson("prompt", "receipt", SCHEMA);
    }

    @Test
    void groqIsCalledFirstWhenConfigured() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        GroqFallbackClient groq = mock(GroqFallbackClient.class);
        when(groq.isConfigured()).thenReturn(true);
        when(groq.generate(eq("prompt"), any(), eq(SCHEMA))).thenReturn("{\"amount\":50000}");
        var client = new GeminiClientImpl("key", builder.build(), groq);

        assertThat(client.generateJson("prompt", "mua 50k", SCHEMA)).isEqualTo("{\"amount\":50000}");
        server.verify();
        verify(groq).generate(eq("prompt"), any(), eq(SCHEMA));
    }

    @Test
    void groqFailureFallsBackToGemini() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/test-model:generateContent"))
                .andRespond(withSuccess("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{\\\"amount\\\":50000}\"}]}}]}", MediaType.APPLICATION_JSON));
        GroqFallbackClient groq = mock(GroqFallbackClient.class);
        when(groq.isConfigured()).thenReturn(true);
        when(groq.generate(eq("prompt"), any(), eq(SCHEMA)))
                .thenThrow(new ute.fit.financemanagement.exception.ApiException(HttpStatus.BAD_GATEWAY, "Groq failed"));
        var client = new GeminiClientImpl("key", builder.build(), groq);

        assertThat(client.generateJson("prompt", "mua 50k", SCHEMA)).isEqualTo("{\"amount\":50000}");
        server.verify();
        verify(groq, times(1)).generate(eq("prompt"), any(), eq(SCHEMA));
    }

    @Test
    void emptyImageResultFallsBackToGemini() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/test-model:generateContent"))
                .andRespond(withSuccess("""
                        {"candidates":[{"content":{"parts":[{"text":"{\\"items\\":[{\\"itemName\\":\\"Dây cáp\\"}]}"}]}}]}
                        """, MediaType.APPLICATION_JSON));
        GroqFallbackClient groq = mock(GroqFallbackClient.class);
        when(groq.isConfigured()).thenReturn(true);
        when(groq.generate(eq("prompt"), any(), eq(SCHEMA)))
                .thenReturn("{\"items\":[]}");
        var client = new GeminiClientImpl("key", builder.build(), groq);

        assertThat(client.generateJsonFromImage("prompt", "image/jpeg", "YWJj", SCHEMA))
                .contains("Dây cáp");
        server.verify();
    }

    @Test
    void groqConvertsImageAndReturnsJson() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://api.groq.com/openai/v1/chat/completions"))
                .andExpect(header("Authorization", "Bearer test-key"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data:image/jpeg;base64,YWJj")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("json_schema")))
                .andExpect(jsonPath("$.response_format.json_schema.schema.properties.items.items.type").value("object"))
                .andExpect(jsonPath("$.response_format.json_schema.schema.properties.items.items.additionalProperties").value(false))
                .andRespond(withSuccess("{\"choices\":[{\"message\":{\"content\":\"{\\\"itemName\\\":\\\"Sữa\\\"}\"}}]}", MediaType.APPLICATION_JSON));
        var client = new GroqFallbackClient("test-key", "qwen/qwen3.8-27b", builder.build());

        var schema = Map.<String, Object>of("type", "OBJECT", "properties",
                Map.of("items", Map.of("type", "ARRAY", "items",
                        Map.of("type", "OBJECT", "properties", Map.of("itemName", Map.of("type", "STRING"))))));
        assertThat(client.generate("Nhận diện ảnh", List.of(
                Map.of("inlineData", Map.of("mimeType", "image/jpeg", "data", "YWJj"))), schema))
                .isEqualTo("{\"itemName\":\"Sữa\"}");
        server.verify();
    }
}
