package ute.fit.financemanagement.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Chỉ chạy khi chủ động bật RUN_GROQ_LIVE_TEST=true và cấp GROQ_API_KEY. */
class GroqLiveTest {
    @Test
    void parsesVietnameseExpenseUsingGroq() {
        assumeTrue("true".equals(System.getenv("RUN_GROQ_LIVE_TEST")));
        String key = System.getenv("GROQ_API_KEY");
        assumeTrue(key != null && !key.isBlank());
        var client = new GroqFallbackClient(key, "qwen/qwen3.8-27b", 15);
        var schema = Map.<String, Object>of("type", "OBJECT", "properties", Map.of(
                "amount", Map.of("type", "NUMBER"), "content", Map.of("type", "STRING")));
        String result = client.generate("Trích xuất số tiền VND và nội dung chi tiêu. 50k là 50000 VND.",
                List.of(Map.of("text", "tôi mua 50k thịt")), schema);
        var json = JsonMapper.builder().build().readTree(result);
        assertThat(json.path("amount").asInt()).isEqualTo(50000);
        assertThat(json.path("content").asString()).isNotBlank();
    }

    @Test
    void parsesReceiptTextWithStructuredFields() {
        assumeTrue("true".equals(System.getenv("RUN_GROQ_LIVE_TEST")));
        String key = System.getenv("GROQ_API_KEY");
        assumeTrue(key != null && !key.isBlank());
        var client = new GroqFallbackClient(key, "openai/gpt-oss-20b", 15);
        var other = org.mockito.Mockito.mock(ute.fit.financemanagement.service.GeminiClient.class);
        var receiptAi = new ReceiptAnalysisClient(client, other, "openai/gpt-oss-20b");
        var schema = Map.<String, Object>of("type", "OBJECT", "properties", Map.of(
                "amount", Map.of("type", "NUMBER"),
                "content", Map.of("type", "STRING"),
                "categoryId", Map.of("type", "INTEGER"),
                "suggestedCategoryName", Map.of("type", "STRING")));
        String result = receiptAi.generateJson(
                "Trích xuất tổng tiền phải thanh toán và chọn categoryId=10 cho thực phẩm. "
                        + "Không chọn tiền khách đưa hoặc tiền thừa. Nếu không rõ, dùng 0 hoặc chuỗi rỗng.",
                "CỬA HÀNG THỰC PHẨM\nThịt heo 50.000\nTổng thanh toán 50.000\nKhách đưa 100.000\nTiền thừa 50.000",
                schema);
        var json = JsonMapper.builder().build().readTree(result);
        assertThat(json.path("amount").asInt()).isEqualTo(50000);
        assertThat(json.path("categoryId").asInt()).isEqualTo(10);
        org.mockito.Mockito.verifyNoInteractions(other);
    }

    @Test
    void readsReceiptImageAndAnalyzesOcrWithGroq() throws Exception {
        assumeTrue("true".equals(System.getenv("RUN_GROQ_LIVE_TEST")));
        String key = System.getenv("GROQ_API_KEY");
        String imagePath = System.getenv("RECEIPT_TEST_IMAGE");
        String executable = System.getenv("TESSERACT_COMMAND");
        assumeTrue(key != null && !key.isBlank() && imagePath != null && executable != null);
        var access = org.mockito.Mockito.mock(ute.fit.financemanagement.service.FamilyAccess.class);
        var categories = org.mockito.Mockito.mock(ute.fit.financemanagement.repository.FinancialCategoryRepository.class);
        var family = ute.fit.financemanagement.entity.Family.create("Gia đình thử", 1L);
        org.mockito.Mockito.when(access.requireFamily(1L)).thenReturn(family);
        org.mockito.Mockito.when(access.requireMember(family, 1L)).thenReturn(family.getMemberships().getFirst());
        org.mockito.Mockito.when(access.canWrite(org.mockito.ArgumentMatchers.any())).thenReturn(true);
        org.mockito.Mockito.when(categories.findByFamilyIdOrderByFinancialCategoryId(1L)).thenReturn(List.of());
        var groq = new GroqFallbackClient(key, "openai/gpt-oss-20b", 15);
        var fallback = org.mockito.Mockito.mock(ute.fit.financemanagement.service.GeminiClient.class);
        var service = new ReceiptOcrServiceImpl(access, new TesseractCliOcrEngine(executable, "vie+eng", 45),
                categories, new ReceiptAnalysisClient(groq, fallback, "openai/gpt-oss-20b"));
        var file = new org.springframework.mock.web.MockMultipartFile("receipt", "receipt.png", "image/png",
                java.nio.file.Files.readAllBytes(java.nio.file.Path.of(imagePath)));

        var result = service.scan(1L, file, 1L);

        assertThat(result.amount()).isEqualByComparingTo("50000");
        assertThat(result.rawData()).contains("50.000");
        assertThat(result.content()).isNotBlank();
        org.mockito.Mockito.verifyNoInteractions(fallback);
    }
}
