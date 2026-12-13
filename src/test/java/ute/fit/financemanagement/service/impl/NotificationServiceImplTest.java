package ute.fit.financemanagement.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import ute.fit.financemanagement.entity.Family;
import ute.fit.financemanagement.entity.FinancialCategory;
import ute.fit.financemanagement.entity.Membership;
import ute.fit.financemanagement.entity.Transaction;
import ute.fit.financemanagement.entity.NotificationRead;
import ute.fit.financemanagement.enums.TransactionStatus;
import ute.fit.financemanagement.enums.TransactionType;
import ute.fit.financemanagement.repository.FamilyRepository;
import ute.fit.financemanagement.repository.FinancialCategoryRepository;
import ute.fit.financemanagement.repository.NotificationRepository;
import ute.fit.financemanagement.repository.NotificationReadRepository;
import ute.fit.financemanagement.repository.PersonRepository;
import ute.fit.financemanagement.repository.TransactionRepository;
import ute.fit.financemanagement.service.FamilyAccess;

class NotificationServiceImplTest {
    @Test
    void showsApprovedTransactionToFamilyMemberAndOwnPendingTransaction() {
        var families = mock(FamilyRepository.class);
        var categories = mock(FinancialCategoryRepository.class);
        var transactions = mock(TransactionRepository.class);
        var people = mock(PersonRepository.class);
        var notifications = mock(NotificationRepository.class);
        var readRepository = mock(NotificationReadRepository.class);
        var access = mock(FamilyAccess.class);
        var family = mock(Family.class);
        var member = mock(Membership.class);
        var category = mock(FinancialCategory.class);
        when(family.getFamilyId()).thenReturn(1L);
        when(family.getName()).thenReturn("Gia đình A");
        when(families.findAllByMember(7L)).thenReturn(List.of(family));
        when(access.requireMember(family, 7L)).thenReturn(member);
        when(access.canRead(member)).thenReturn(true);
        when(category.getFinancialCategoryId()).thenReturn(10L);
        when(category.getInitialBalance()).thenReturn(BigDecimal.ZERO);
        when(categories.findByFamilyIdOrderByFinancialCategoryId(1L)).thenReturn(List.of(category));
        var approved = Transaction.builder().transactionId(12L).createdPersonId(7L)
                .content("Thịt").amount(BigDecimal.valueOf(50000)).build();
        var pending = Transaction.builder().transactionId(13L).createdPersonId(7L)
                .content("Cá").amount(BigDecimal.valueOf(60000)).build();
        var otherPending = Transaction.builder().transactionId(14L).createdPersonId(8L)
                .content("Khác").amount(BigDecimal.valueOf(70000)).build();
        when(transactions.findByFinancialCategoryIdInAndTransactionStatusAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
                eq(List.of(10L)), eq(TransactionStatus.APPROVED), any(), any())).thenReturn(List.of(approved));
        when(transactions.findByFinancialCategoryIdInAndTransactionStatusIn(
                List.of(10L), List.of(TransactionStatus.PENDING, TransactionStatus.REVIEW)))
                .thenReturn(List.of(pending, otherPending));
        when(transactions.sumAmount(List.of(10L), TransactionType.EXPENSE, TransactionStatus.APPROVED))
                .thenReturn(BigDecimal.ZERO);
        when(readRepository.findByPersonId(7L)).thenReturn(List.of(new NotificationRead(7L, 2_000_000_000_012L)));
        var service = new NotificationServiceImpl(families, categories, transactions, people, notifications, readRepository, access);

        var recentNotice = mock(ute.fit.financemanagement.entity.Notification.class);
        when(recentNotice.getNotificationId()).thenReturn(90L);
        when(recentNotice.getCreatedAt()).thenReturn(LocalDateTime.now());
        var oldNotice = mock(ute.fit.financemanagement.entity.Notification.class);
        when(oldNotice.getCreatedAt()).thenReturn(LocalDateTime.now().toLocalDate().withDayOfMonth(1).atStartOfDay().minusSeconds(1));
        when(notifications.findForPerson(7L)).thenReturn(List.of(oldNotice, recentNotice));

        var result = service.listMine(7L);

        assertThat(result).hasSize(3);
        assertThat(result.getFirst().id()).isEqualTo(-90L);
        assertThat(result).anySatisfy(n -> {
            assertThat(n.kind()).isEqualTo("TRANSACTION_ACTIVITY");
            assertThat(n.message()).contains("Thịt", "50.000", "Gia đình A");
            assertThat(n.familyId()).isEqualTo(1L);
            assertThat(n.transactionId()).isEqualTo(12L);
            assertThat(n.read()).isTrue();
        });
        assertThat(result).anySatisfy(n -> assertThat(n.title()).isEqualTo("Giao dịch chờ duyệt"));
        assertThat(result).noneSatisfy(n -> assertThat(n.message()).contains("Khác"));
        service.markRead(7L, 2_000_000_000_013L);
        verify(readRepository).save(argThat(read -> read.getPersonId().equals(7L)
                && read.getNotificationId().equals(2_000_000_000_013L)));
        assertThatThrownBy(() -> service.markRead(7L, 2_000_000_000_014L))
                .isInstanceOf(ute.fit.financemanagement.exception.ApiException.class);
    }
}
