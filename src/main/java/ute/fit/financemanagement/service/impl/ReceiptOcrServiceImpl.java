package ute.fit.financemanagement.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import ute.fit.financemanagement.dto.response.ReceiptOcrResponse;
import ute.fit.financemanagement.entity.FinancialCategory;
import ute.fit.financemanagement.enums.CategoryStatus;
import ute.fit.financemanagement.enums.TransactionType;
import ute.fit.financemanagement.exception.ApiException;
import ute.fit.financemanagement.repository.FinancialCategoryRepository;
import ute.fit.financemanagement.service.FamilyAccess;
import ute.fit.financemanagement.service.ReceiptOcrEngine;
import ute.fit.financemanagement.service.ReceiptOcrService;

@Service
@RequiredArgsConstructor
public class ReceiptOcrServiceImpl implements ReceiptOcrService {
    static final long MAX_IMAGE_BYTES = 5L * 1024 * 1024;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern AMOUNT = Pattern.compile("(?<!\\d)(\\d{1,3}(?:[.,\\s]\\d{3})+|\\d+)(?:[.,](\\d{1,2}))?(?!\\d)");
    private static final List<String> TOTAL_LABELS = List.of(
            "tong gia tri phai tra", "so tien phai tra", "tong tien phai thanh toan",
            "tien can thanh toan", "tong thanh toan", "tien thanh toan", "amount due",
            "total payment", "grand total", "total", "tong cong", "tong tien", "thanh tien");
    private static final List<String> EXCLUDED_LABELS = List.of(
            "subtotal", "sub total", "so luong", "quantity", "khach dua", "khach tra",
            "tien thua", "tien tra lai", "giam gia", "chiet khau");
    private static final MapSchema SCHEMA = new MapSchema();

    private final FamilyAccess access;
    private final ReceiptOcrEngine engine;
    private final FinancialCategoryRepository categories;
    private final ReceiptAnalysisClient ai;

    @Override
    @Transactional(readOnly = true)
    public ReceiptOcrResponse scan(Long familyId, MultipartFile receipt, Long personId) {
        if (familyId == null) throw ApiException.badRequest("Thiếu gia đình.");
        if (receipt == null || receipt.isEmpty()) throw ApiException.badRequest("Chưa chọn ảnh hóa đơn.");
        if (receipt.getSize() > MAX_IMAGE_BYTES) throw ApiException.badRequest("Ảnh hóa đơn vượt quá 5 MiB.");

        byte[] bytes;
        try {
            bytes = receipt.getBytes();
        } catch (IOException exception) {
            throw ApiException.badRequest("Không thể đọc ảnh hóa đơn.");
        }
        if (bytes.length > MAX_IMAGE_BYTES) throw ApiException.badRequest("Ảnh hóa đơn vượt quá 5 MiB.");
        String detectedType = detectType(bytes);
        if (detectedType == null) throw ApiException.badRequest("File không phải ảnh JPEG, PNG hoặc WebP hợp lệ.");
        String declaredType = receipt.getContentType();
        if (declaredType != null && !declaredType.isBlank() && !detectedType.equalsIgnoreCase(declaredType.trim())) {
            throw ApiException.badRequest("Định dạng ảnh không khớp nội dung file.");
        }

        var family = access.requireFamily(familyId);
        var membership = access.requireMember(family, personId);
        if (!access.canWrite(membership)) throw ApiException.forbidden("Bạn không có quyền ghi giao dịch trong gia đình này.");

        ReceiptOcrEngine.Recognition recognized = engine.recognize(bytes);
        String rawText = recognized == null || recognized.rawText() == null ? "" : recognized.rawText().trim();
        if (rawText.isEmpty()) throw ApiException.badRequest("Không đọc được nội dung hóa đơn.");
        if (rawText.length() > 20_000) rawText = rawText.substring(0, 20_000);

        List<FinancialCategory> activeCategories = categories
                .findByFamilyIdOrderByFinancialCategoryId(familyId).stream()
                .filter(category -> category.getCategoryStatus() == CategoryStatus.ACTIVE)
                .toList();
        return analyze(rawText, recognized.largestTextLine(), activeCategories);
    }

    static ReceiptOcrResponse parseResult(String text) {
        String safeText = text == null ? "" : text.trim();
        return new ReceiptOcrResponse(TransactionType.EXPENSE, extractAmount(safeText),
                null, null, null, safeText, null);
    }

    private ReceiptOcrResponse analyze(String rawText, String storeName, List<FinancialCategory> activeCategories) {
        BigDecimal amount = extractAmount(rawText);
        String content = storeName == null || storeName.isBlank() ? null : storeName.trim();
        Long categoryId = null;
        String categoryName = null;
        String suggestedCategoryName = null;
        try {
            JsonNode suggestion = JSON.readTree(ai.generateJson(
                    "Đọc nội dung OCR hóa đơn. Chỉ gợi ý content và categoryId/suggestedCategoryName; không tự đoán amount. "
                            + "Trả JSON với amount, content, categoryId, suggestedCategoryName.",
                    rawText, SCHEMA.value()));
            String suggestedContent = textOrNull(suggestion.path("content").asText(null));
            if (suggestedContent != null) content = suggestedContent;
            Long proposedId = suggestion.path("categoryId").isIntegralNumber()
                    ? suggestion.path("categoryId").asLong() : null;
            if (proposedId != null) {
                FinancialCategory match = activeCategories.stream()
                        .filter(category -> proposedId.equals(category.getFinancialCategoryId()))
                        .findFirst().orElse(null);
                if (match != null) {
                    categoryId = match.getFinancialCategoryId();
                    categoryName = match.getName();
                }
            }
            if (categoryId == null) suggestedCategoryName = textOrNull(
                    suggestion.path("suggestedCategoryName").asText(null));
        } catch (RuntimeException | IOException ignored) {
            // OCR and deterministic total extraction still produce a usable suggestion.
        }
        return new ReceiptOcrResponse(TransactionType.EXPENSE, amount, content,
                categoryId, categoryName, rawText, suggestedCategoryName);
    }

    private static String textOrNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static BigDecimal extractAmount(String text) {
        BigDecimal selected = null;
        int selectedPriority = 0;
        for (String line : text.split("\\R")) {
            String normalized = normalize(line);
            if (EXCLUDED_LABELS.stream().anyMatch(normalized::contains)) continue;
            String label = TOTAL_LABELS.stream().filter(normalized::contains)
                    .max(java.util.Comparator.comparingInt(String::length)).orElse(null);
            if (label == null) continue;
            int start = normalized.indexOf(label) + label.length();
            Matcher matcher = AMOUNT.matcher(line.substring(Math.min(start, line.length())));
            if (!matcher.find()) continue;
            String digits = matcher.group(1).replaceAll("[.,\\s]", "");
            try {
                BigDecimal amount = new BigDecimal(digits);
                int priority = label.length();
                if (priority > selectedPriority) {
                    selected = amount;
                    selectedPriority = priority;
                } else if (priority == selectedPriority && !amount.equals(selected)) {
                    return null;
                }
            } catch (NumberFormatException ignored) {
                // Ignore malformed OCR numbers.
            }
        }
        return selected;
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .replace('đ', 'd').replace('Đ', 'D').toLowerCase(Locale.ROOT);
    }

    private static String detectType(byte[] bytes) {
        if (bytes.length >= 3 && (bytes[0] & 255) == 255 && (bytes[1] & 255) == 216 && (bytes[2] & 255) == 255) return "image/jpeg";
        if (bytes.length >= 8 && (bytes[0] & 255) == 137 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G') return "image/png";
        if (bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') return "image/webp";
        return null;
    }

    private static final class MapSchema {
        java.util.Map<String, Object> value() {
            return java.util.Map.of("type", "OBJECT", "properties", java.util.Map.of(
                    "amount", java.util.Map.of("type", "NUMBER"),
                    "content", java.util.Map.of("type", "STRING"),
                    "categoryId", java.util.Map.of("type", "INTEGER"),
                    "suggestedCategoryName", java.util.Map.of("type", "STRING")));
        }
    }
}
