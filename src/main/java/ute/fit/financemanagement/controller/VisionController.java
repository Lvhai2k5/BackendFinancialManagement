package ute.fit.financemanagement.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import ute.fit.financemanagement.dto.response.ReceiptOcrResponse;
import ute.fit.financemanagement.dto.request.VisionRequests;
import ute.fit.financemanagement.dto.response.VoiceResponses;
import ute.fit.financemanagement.security.CurrentUser;
import ute.fit.financemanagement.service.ReceiptOcrService;
import ute.fit.financemanagement.service.VisionScanService;

@RestController
@RequestMapping("/api/v1/vision")
@RequiredArgsConstructor
public class VisionController {

    private final VisionScanService visionScanService;
    private final ReceiptOcrService receiptOcrService;

    /** Chỉ trả gợi ý điền form (200), không tạo tài nguyên nên không dùng 201. */
    @PostMapping("/scan-item")
    public VoiceResponses.Parsed scanItem(@Valid @RequestBody VisionRequests.ScanItem request) {
        return visionScanService.scanItem(request, CurrentUser.get().personId());
    }

    /** Trích xuất gợi ý từ ảnh hóa đơn; không tạo giao dịch tại endpoint này. */
    @PostMapping(value = "/scan-receipt", consumes = "multipart/form-data")
    public ReceiptOcrResponse scanReceipt(
            @RequestParam Long familyId,
            @RequestPart("receipt") MultipartFile receipt) {
        return receiptOcrService.scan(familyId, receipt, CurrentUser.get().personId());
    }
}
