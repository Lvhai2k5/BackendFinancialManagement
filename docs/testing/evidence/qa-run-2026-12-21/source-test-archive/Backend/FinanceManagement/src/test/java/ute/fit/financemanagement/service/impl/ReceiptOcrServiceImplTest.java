package ute.fit.financemanagement.service.impl;

import java.math.BigDecimal;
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
