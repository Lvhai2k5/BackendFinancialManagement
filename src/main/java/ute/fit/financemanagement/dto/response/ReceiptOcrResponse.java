package ute.fit.financemanagement.dto.response;

import java.math.BigDecimal;
import ute.fit.financemanagement.enums.TransactionType;

public record ReceiptOcrResponse(
        TransactionType transactionType,
        BigDecimal amount,
        String content,
        Long financialCategoryId,
        String categoryName,
        String rawData,
        String suggestedCategoryName) { }
