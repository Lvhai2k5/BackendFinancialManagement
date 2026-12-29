package ute.fit.financemanagement.dto.request;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;
import ute.fit.financemanagement.enums.TransactionType;

public final class TransactionRequests {

    private TransactionRequests() {
    }

    public record Create(
            @NotNull(message = "Thiếu danh mục tài chính") Long financialCategoryId,
            @NotBlank(message = "Nội dung giao dịch không được để trống") String content,
            @NotNull(message = "Số tiền không được để trống")
            @DecimalMax(value = "999999999999.999", message = "Số tiền vượt quá giới hạn cho phép")
            @DecimalMin(value = "0.001", message = "Số tiền phải lớn hơn 0") BigDecimal amount,
            @NotNull(message = "Thiếu loại giao dịch") TransactionType transactionType,
            UUID clientRequestId,
            LocalDateTime occurredAt,
            Long expectedPersonId,
            @Size(max = 20_000, message = "Dữ liệu OCR gốc quá dài") String rawData) {
    }
}
