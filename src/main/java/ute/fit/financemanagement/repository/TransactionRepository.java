package ute.fit.financemanagement.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ute.fit.financemanagement.entity.Transaction;
import ute.fit.financemanagement.enums.TransactionStatus;
import ute.fit.financemanagement.enums.TransactionType;

public interface TransactionRepository extends JpaRepository<Transaction, Long> {

    Page<Transaction> findByFinancialCategoryIdIn(Collection<Long> categoryIds, Pageable pageable);

    List<Transaction> findByFinancialCategoryIdInAndTransactionStatusIn(
            Collection<Long> categoryIds, Collection<TransactionStatus> statuses);

    List<Transaction> findByFinancialCategoryIdInAndTransactionStatusAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
            Collection<Long> categoryIds, TransactionStatus status, LocalDateTime start, LocalDateTime end);

    List<Transaction> findTop10ByFinancialCategoryIdInAndTransactionStatusOrderByCreatedAtDescTransactionIdDesc(
            Collection<Long> categoryIds, TransactionStatus status);

    Optional<Transaction> findByCreatedPersonIdAndClientRequestId(Long personId, UUID clientRequestId);

    @Query("select coalesce(sum(t.amount), 0) from Transaction t "
            + "where t.financialCategoryId in :ids and t.transactionType = :type "
            + "and t.transactionStatus = :status and t.createdAt < :end "
            + "and t.createdAt >= coalesce(:start, t.createdAt)")
    BigDecimal sumAmountInPeriod(@Param("ids") Collection<Long> categoryIds,
                                 @Param("type") TransactionType type,
                                 @Param("status") TransactionStatus status,
                                 @Param("start") LocalDateTime start,
                                 @Param("end") LocalDateTime end);

    @Query("select coalesce(sum(t.amount), 0) from Transaction t "
            + "where t.financialCategoryId in :ids and t.transactionType = :type "
            + "and t.transactionStatus = :status and t.createdAt >= :start")
    BigDecimal sumAmountSince(@Param("ids") Collection<Long> categoryIds,
                              @Param("type") TransactionType type,
                              @Param("status") TransactionStatus status,
                              @Param("start") LocalDateTime start);

    @Query("select coalesce(sum(t.amount), 0) from Transaction t "
            + "where t.financialCategoryId in :ids and t.transactionType = :type "
            + "and t.transactionStatus = :status")
    BigDecimal sumAmount(@Param("ids") Collection<Long> categoryIds,
                         @Param("type") TransactionType type,
                         @Param("status") TransactionStatus status);
}
