package ute.fit.financemanagement.service;

import org.springframework.web.multipart.MultipartFile;
import ute.fit.financemanagement.dto.response.ReceiptOcrResponse;

public interface ReceiptOcrService {

    ReceiptOcrResponse scan(Long familyId, MultipartFile receipt, Long personId);
}
