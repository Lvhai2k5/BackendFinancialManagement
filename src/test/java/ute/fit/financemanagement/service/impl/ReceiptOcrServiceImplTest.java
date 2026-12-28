package ute.fit.financemanagement.service.impl;

import java.math.BigDecimal;
import java.util.List;
import ute.fit.financemanagement.entity.FinancialCategory;
import ute.fit.financemanagement.enums.CategoryStatus;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import ute.fit.financemanagement.entity.Family;
import ute.fit.financemanagement.enums.FamilyPermission;
import ute.fit.financemanagement.exception.ApiException;
import ute.fit.financemanagement.service.FamilyAccess;
import ute.fit.financemanagement.service.ReceiptOcrEngine;
import ute.fit.financemanagement.repository.FinancialCategoryRepository;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ReceiptOcrServiceImplTest {
    private final FamilyAccess access = mock(FamilyAccess.class);
    private final ReceiptOcrEngine engine = mock(ReceiptOcrEngine.class);
    private final FinancialCategoryRepository categories = mock(FinancialCategoryRepository.class);
    private final ReceiptAnalysisClient ai = mock(ReceiptAnalysisClient.class);
    private final ReceiptOcrServiceImpl service = new ReceiptOcrServiceImpl(access, engine, categories, ai);
    private final Family family = Family.create("Tổ ấm", 1L);

    private ReceiptOcrEngine.Recognition receipt(String total, double confidence) {
        String merchant = "TRÀ SỮA PHONG VỊ";
        var word = new ReceiptOcrEngine.TextWord(total, 0, 20, 100, 10, confidence);
        var line = new ReceiptOcrEngine.TextLine(total, 0, 20, 100, 10, confidence, List.of(word));
        return new ReceiptOcrEngine.Recognition(merchant + "\n" + total
                + "\nKhách đưa: 200.000\nTiền thừa: 100.000", merchant, List.of(line));
    }

    @Test
    void stopsOnlyForUnambiguousHighConfidencePaymentTotal() {
        String total = "Tiền thanh toán: 100.000";
        assertTrue(ReceiptOcrServiceImpl.isReliableReceipt(receipt(total, 95)));
        assertFalse(ReceiptOcrServiceImpl.isReliableReceipt(receipt(total, 89)));
        assertFalse(ReceiptOcrServiceImpl.isReliableReceipt(receipt("Tổng tiền: 100.000", 95)));
        assertFalse(ReceiptOcrServiceImpl.isReliableReceipt(receipt(total + " 200.000", 95)));
        assertFalse(ReceiptOcrServiceImpl.isReliableReceipt(receipt(total + "\nSố tiền phải trả: 50.000", 95)));
    }

    @Test
    void skipsAiOnlyWithReliableTotalAndMatchingActiveCategory() {
        when(access.requireFamily(1L)).thenReturn(family);
        when(access.requireMember(family, 1L)).thenReturn(family.getMemberships().getFirst());
        when(access.canWrite(any())).thenReturn(true);
        var category = mock(FinancialCategory.class);
        when(category.getName()).thenReturn("Trà sữa");
        when(category.getFinancialCategoryId()).thenReturn(7L);
        when(category.getCategoryStatus()).thenReturn(CategoryStatus.ACTIVE);
        when(categories.findByFamilyIdOrderByFinancialCategoryId(1L)).thenReturn(List.of(category), List.of());
        when(engine.recognize(any())).thenReturn(receipt("Tiền thanh toán: 100.000", 95));

        var result = service.scan(1L, jpeg(), 1L);
        assertEquals(new BigDecimal("100000"), result.amount());
        assertEquals(7L, result.financialCategoryId());
        verifyNoInteractions(ai);
        service.scan(1L, jpeg(), 1L);
        verify(ai).generateJson(anyString(), anyString(), any());
    }

    @Test
    void extractsAmountFromVietnameseReceiptAndReturnsOcrText() {
        when(access.requireFamily(1L)).thenReturn(family);
        when(access.requireMember(family, 1L)).thenReturn(family.getMemberships().getFirst());
        when(access.canWrite(any())).thenReturn(true);
        when(engine.recognize(any())).thenReturn(new ReceiptOcrEngine.Recognition(
                "TRÀ SỮA PHONG VỊ\nTỔNG SỐ LƯỢNG: 3\nTiền thanh toán: 100,000\nKhách đưa: 200,000\nTiền thừa: 100,000",
                "TRÀ SỮA PHONG VỊ"));
        when(categories.findByFamilyIdOrderByFinancialCategoryId(1L)).thenReturn(java.util.List.of());

        var result = service.scan(1L, jpeg(), 1L);

        assertEquals(new BigDecimal("100000"), result.amount());
        assertEquals("TRÀ SỮA PHONG VỊ", result.content());
        assertNull(result.financialCategoryId());
        assertTrue(result.rawData().contains("Tiền thanh toán"));
        verify(engine).recognize(any());
    }

    @Test
    void usesAiOnOcrTextAndValidatesItsSuggestions() {
        when(access.requireFamily(1L)).thenReturn(family);
        when(access.requireMember(family, 1L)).thenReturn(family.getMemberships().getFirst());
        when(access.canWrite(any())).thenReturn(true);
        when(engine.recognize(any())).thenReturn(new ReceiptOcrEngine.Recognition(
                "CỬA HÀNG\nTổng thanh toán: 50.000", "CỬA HÀNG"));
        when(categories.findByFamilyIdOrderByFinancialCategoryId(1L)).thenReturn(java.util.List.of());
        when(ai.generateJson(anyString(), anyString(), any())).thenReturn(
                "{\"amount\":50000,\"content\":\"Mua thịt\",\"categoryId\":999,\"suggestedCategoryName\":\"Thực phẩm\"}");

        var result = service.scan(1L, jpeg(), 1L);

        assertEquals(new BigDecimal("50000"), result.amount());
        assertEquals("Mua thịt", result.content());
        assertNull(result.financialCategoryId());
        assertEquals("Thực phẩm", result.suggestedCategoryName());
        assertTrue(result.rawData().contains("50.000"));
        verify(ai).generateJson(anyString(), contains("50.000"), any());
    }

    @Test
    void ignoresAmountNotPresentInReceiptAndFallsBackWhenAiFails() {
        when(access.requireFamily(1L)).thenReturn(family);
        when(access.requireMember(family, 1L)).thenReturn(family.getMemberships().getFirst());
        when(access.canWrite(any())).thenReturn(true);
        when(engine.recognize(any())).thenReturn(new ReceiptOcrEngine.Recognition(
                "CỬA HÀNG\nTổng thanh toán: 50.000", "CỬA HÀNG"));
        when(categories.findByFamilyIdOrderByFinancialCategoryId(1L)).thenReturn(java.util.List.of());
        when(ai.generateJson(anyString(), anyString(), any()))
                .thenReturn("{\"amount\":90000,\"content\":null,\"categoryId\":null,\"suggestedCategoryName\":null}")
                .thenThrow(new ApiException(org.springframework.http.HttpStatus.BAD_GATEWAY, "unavailable"));
        assertEquals(new BigDecimal("50000"), service.scan(1L, jpeg(), 1L).amount());
        assertEquals(new BigDecimal("50000"), service.scan(1L, jpeg(), 1L).amount());
    }

    @Test
    void doesNotInventAmountWhenTotalCannotBeRecognized() {
        var result = ReceiptOcrServiceImpl.parseResult("CỬA HÀNG\nMua hàng 125.000\nTiền thừa 5.000");
        assertNull(result.amount());
    }

    @Test
    void rejectsOversizedAndUnsupportedFilesBeforeOcr() {
        var tooLarge = new MockMultipartFile("receipt", "large.jpg", "image/jpeg",
                new byte[(int) ReceiptOcrServiceImpl.MAX_IMAGE_BYTES + 1]);
        assertEquals(400, assertThrows(ApiException.class, () -> service.scan(1L, tooLarge, 1L))
                .getStatus().value());
        var invalid = new MockMultipartFile("receipt", "bad.jpg", "image/jpeg", new byte[] {1, 2, 3});
        assertEquals(400, assertThrows(ApiException.class, () -> service.scan(1L, invalid, 1L))
                .getStatus().value());
        verifyNoInteractions(engine);
    }

    @Test
    void rejectsMemberWithoutWritePermission() {
        family.addMember(2L, java.util.List.of(FamilyPermission.READ));
        when(access.requireFamily(1L)).thenReturn(family);
        when(access.requireMember(family, 2L)).thenReturn(family.getMemberships().getLast());
        when(access.canWrite(any())).thenReturn(false);
        assertEquals(403, assertThrows(ApiException.class, () -> service.scan(1L, jpeg(), 2L))
                .getStatus().value());
        verifyNoInteractions(engine);
    }

    @Test
    void tesseractUnavailableReturnsClearServiceError() {
        var engine = new TesseractCliOcrEngine("missing-tesseract-command-hopefully", "vie+eng", 2);
        var error = assertThrows(ApiException.class, () -> engine.recognize(new byte[] {1}));
        assertEquals(503, error.getStatus().value());
    }

    private static MockMultipartFile jpeg() {
        return new MockMultipartFile("receipt", "receipt.jpg", "image/jpeg",
                new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x01});
    }
}
