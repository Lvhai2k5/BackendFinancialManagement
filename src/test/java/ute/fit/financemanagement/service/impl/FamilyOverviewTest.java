package ute.fit.financemanagement.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ute.fit.financemanagement.entity.Family;
import ute.fit.financemanagement.entity.FinancialCategory;
import ute.fit.financemanagement.entity.Membership;
import ute.fit.financemanagement.entity.Person;
import ute.fit.financemanagement.entity.Transaction;
import ute.fit.financemanagement.enums.CategoryStatus;
import ute.fit.financemanagement.enums.TransactionStatus;
import ute.fit.financemanagement.enums.TransactionType;
import ute.fit.financemanagement.exception.ApiException;
import ute.fit.financemanagement.repository.AccountRepository;
import ute.fit.financemanagement.repository.FamilyRepository;
import ute.fit.financemanagement.repository.FinancialCategoryRepository;
import ute.fit.financemanagement.repository.PersonRepository;
import ute.fit.financemanagement.repository.NotificationRepository;
import ute.fit.financemanagement.repository.TransactionRepository;
import ute.fit.financemanagement.service.FamilyAccess;

@ExtendWith(MockitoExtension.class)
class FamilyOverviewTest {

    @Mock private FamilyRepository familyRepository;
    @Mock private FinancialCategoryRepository categoryRepository;
    @Mock private TransactionRepository transactionRepository;
    @Mock private PersonRepository personRepository;
    @Mock private AccountRepository accountRepository;
    @Mock private NotificationRepository notificationRepository;
    @Mock private FamilyAccess access;

    private FamilyServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new FamilyServiceImpl(familyRepository, categoryRepository, transactionRepository,
                personRepository, accountRepository, notificationRepository, access);
    }

    @Test
    void returnsLifetimeApprovedTotalsCategoryUsageAndTenRecentApprovedTransactions() {
        Family family = mock(Family.class);
        Membership membership = mock(Membership.class);
        FinancialCategory category = mock(FinancialCategory.class);
        Transaction transaction = mock(Transaction.class);
        Person person = mock(Person.class);
        when(access.requireFamily(7L)).thenReturn(family);
        when(access.requireMember(family, 3L)).thenReturn(membership);
        when(access.canRead(membership)).thenReturn(true);
        when(categoryRepository.findByFamilyIdOrderByFinancialCategoryId(7L)).thenReturn(List.of(category));
        when(category.getFinancialCategoryId()).thenReturn(11L);
        when(category.getInitialBalance()).thenReturn(new BigDecimal("5000000"));
        when(category.getName()).thenReturn("Giáo dục");
        when(category.getCategoryStatus()).thenReturn(CategoryStatus.ACTIVE);
        when(category.getAmountOfWarning()).thenReturn(new BigDecimal("4000000"));
        when(category.getAmountOfEmergency()).thenReturn(new BigDecimal("5000000"));
        when(transactionRepository.sumAmount(List.of(11L), TransactionType.INCOME,
                TransactionStatus.APPROVED)).thenReturn(new BigDecimal("1000000"));
        when(transactionRepository.sumAmount(List.of(11L), TransactionType.EXPENSE,
                TransactionStatus.APPROVED)).thenReturn(new BigDecimal("1200000"));
        when(transactionRepository.findTop10ByFinancialCategoryIdInAndTransactionStatusOrderByCreatedAtDescTransactionIdDesc(
                List.of(11L), TransactionStatus.APPROVED)).thenReturn(List.of(transaction));
        when(transaction.getCreatedPersonId()).thenReturn(3L);
        when(transaction.getFinancialCategoryId()).thenReturn(11L);
        when(transaction.getTransactionId()).thenReturn(21L);
        when(transaction.getContent()).thenReturn("Sách giáo khoa");
        when(transaction.getAmount()).thenReturn(new BigDecimal("1200000"));
        when(transaction.getTransactionType()).thenReturn(TransactionType.EXPENSE);
        when(transaction.getTransactionStatus()).thenReturn(TransactionStatus.APPROVED);
        when(personRepository.findAllById(List.of(3L))).thenReturn(List.of(person));
        when(person.getPersonId()).thenReturn(3L);
        when(person.getName()).thenReturn("An");

        var result = service.overview(7L, 3L);

        assertThat(result.balance()).isEqualByComparingTo("4800000");
        assertThat(result.income()).isEqualByComparingTo("1000000");
        assertThat(result.expense()).isEqualByComparingTo("1200000");
        assertThat(result.categories()).singleElement().satisfies(progress -> {
            assertThat(progress.spent()).isEqualByComparingTo("1200000");
            assertThat(progress.limitAmount()).isEqualByComparingTo("5000000");
            assertThat(progress.usagePercent()).isEqualByComparingTo("24.00");
            assertThat(progress.allocationPercent()).isEqualTo(100);
            assertThat(progress.amountOfWarning()).isEqualByComparingTo("4000000");
            assertThat(progress.amountOfEmergency()).isEqualByComparingTo("5000000");
        });
        assertThat(result.recentTransactions()).hasSize(1);
        assertThat(result.recentTransactions().getFirst().categoryName()).isEqualTo("Giáo dục");
    }

    @Test
    void monthlyResetUsesVietnamMidnightAndClampsShortMonths() {
        Family family = Family.create("Nhà A", 1L);
        family.configureMonthlyReset(31, LocalDate.of(2027, 1, 31));
        assertThat(family.budgetStartDate(LocalDate.of(2027, 2, 27))).isNull();
        assertThat(family.nextResetDate(LocalDate.of(2027, 2, 27))).isEqualTo("2027-02-28");
        assertThat(family.budgetStartDate(LocalDate.of(2027, 2, 28))).isEqualTo("2027-02-28");
        assertThat(family.budgetStartDate(LocalDate.of(2027, 3, 30))).isEqualTo("2027-02-28");
        assertThat(family.budgetStartDate(LocalDate.of(2027, 3, 31))).isEqualTo("2027-03-31");
        assertThat(family.budgetStartDate(LocalDate.of(2028, 2, 29))).isEqualTo("2028-02-29");
        family.configureMonthlyReset(1, Family.budgetToday().minusYears(2));
        LocalDateTime expected = Family.budgetToday().withDayOfMonth(1)
                .atStartOfDay(ZoneId.of("Asia/Ho_Chi_Minh"))
                .withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        assertThat(family.budgetStart()).isEqualTo(expected);
    }

    @Test
    void changingOrDisablingSchedulePreservesLastReset() {
        Family family = Family.create("Nhà A", 1L);
        family.configureMonthlyReset(5, LocalDate.of(2027, 1, 1));
        family.configureMonthlyReset(20, LocalDate.of(2027, 2, 10));
        assertThat(family.budgetStartDate(LocalDate.of(2027, 2, 19))).isEqualTo("2027-02-05");
        assertThat(family.budgetStartDate(LocalDate.of(2027, 2, 20))).isEqualTo("2027-02-20");
        family.configureMonthlyReset(null, LocalDate.of(2027, 2, 21));
        assertThat(family.nextResetDate(LocalDate.of(2027, 3, 1))).isNull();
        assertThat(family.budgetStartDate(LocalDate.of(2027, 4, 1))).isEqualTo("2027-02-20");
    }

    @Test
    void overviewAfterResetUsesOnlyCurrentApprovedTransactions() {
        Family family = mock(Family.class);
        Membership member = mock(Membership.class);
        FinancialCategory category = mock(FinancialCategory.class);
        var start = LocalDateTime.of(2027, 1, 4, 17, 0);
        when(access.requireFamily(7L)).thenReturn(family);
        when(access.requireMember(family, 3L)).thenReturn(member);
        when(access.canRead(member)).thenReturn(true);
        when(family.budgetStart()).thenReturn(start);
        when(categoryRepository.findByFamilyIdOrderByFinancialCategoryId(7L)).thenReturn(List.of(category));
        when(category.getFinancialCategoryId()).thenReturn(11L);
        when(category.getInitialBalance()).thenReturn(new BigDecimal("5000000"));
        when(category.getCategoryStatus()).thenReturn(CategoryStatus.ACTIVE);
        when(transactionRepository.sumAmountSince(List.of(11L), TransactionType.INCOME,
                TransactionStatus.APPROVED, start)).thenReturn(BigDecimal.ZERO);
        when(transactionRepository.sumAmountSince(List.of(11L), TransactionType.EXPENSE,
                TransactionStatus.APPROVED, start)).thenReturn(new BigDecimal("200000"));
        var result = service.overview(7L, 3L);
        assertThat(result.balance()).isEqualByComparingTo("4800000");
        assertThat(result.categories().getFirst().usagePercent()).isEqualByComparingTo("4.00");
    }

    @Test
    void rejectsMemberWithoutReadPermissionBeforeLoadingFinancialData() {
        Family family = mock(Family.class);
        Membership membership = mock(Membership.class);
        when(access.requireFamily(7L)).thenReturn(family);
        when(access.requireMember(family, 3L)).thenReturn(membership);
        when(access.canRead(membership)).thenReturn(false);

        assertThatThrownBy(() -> service.overview(7L, 3L))
                .isInstanceOf(ApiException.class);
        verifyNoInteractions(categoryRepository, transactionRepository, personRepository);
    }
}
