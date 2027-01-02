package ute.fit.financemanagement.dto.response;

import java.math.BigDecimal;
import java.util.List;
import ute.fit.financemanagement.enums.TransactionType;

public final class VoiceResponses {

    private VoiceResponses() {
    }

    public record Item(
            TransactionType transactionType,
            BigDecimal amount,
            String content,
            Long financialCategoryId,
            String categoryName) {
    }

    /** Gi? c?c tr??ng c?a g?i ? ??u ti?n cho ?ng d?ng phi?n b?n c?. */
    public record Parsed(
            TransactionType transactionType,
            BigDecimal amount,
            String content,
            Long financialCategoryId,
            String categoryName,
            List<Item> items) {

        public static Parsed from(List<Item> items) {
            Item first = items.getFirst();
            return new Parsed(first.transactionType(), first.amount(), first.content(),
                    first.financialCategoryId(), first.categoryName(), List.copyOf(items));
        }
    }
}
