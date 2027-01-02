package ute.fit.financemanagement.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ute.fit.financemanagement.dto.request.TransactionRequests;
import ute.fit.financemanagement.entity.Family;
import ute.fit.financemanagement.entity.FinancialCategory;
import ute.fit.financemanagement.entity.Membership;
import ute.fit.financemanagement.entity.Person;
import ute.fit.financemanagement.entity.Transaction;
import ute.fit.financemanagement.enums.CategoryStatus;
import ute.fit.financemanagement.enums.TransactionStatus;
import ute.fit.financemanagement.enums.TransactionType;
import ute.fit.financemanagement.exception.ApiException;
import ute.fit.financemanagement.repository.FamilyRepository;
import ute.fit.financemanagement.repository.FinancialCategoryRepository;
import ute.fit.financemanagement.repository.PersonRepository;
import ute.fit.financemanagement.repository.TransactionRepository;
import ute.fit.financemanagement.service.ActivityAudit;
import ute.fit.financemanagement.service.FamilyAccess;

@ExtendWith(MockitoExtension.class)
class TransactionServiceImplTest {

    private static final Long PERSON_ID = 21L;
    private static final Long FAMILY_ID = 7L;
    private static final Long CATEGORY_ID = 11L;

    @Mock private TransactionRepository transactionRepository;
    @Mock private FinancialCategoryRepository categoryRepository;
    @Mock private FamilyRepository familyRepository;
    @Mock private PersonRepository personRepository;
    @Mock private FamilyAccess access;
    @Mock private ActivityAudit activityAudit;

    private TransactionServiceImpl service;
    private Family family;
    private Membership membership;
    private FinancialCategory category;

    @BeforeEach
    void setUp() {
        service = new TransactionServiceImpl(transactionRepository, categoryRepository, familyRepository,
                personRepository, access, activityAudit);
        family = mock(Family.class);
        membership = mock(Membership.class);
        category = mock(FinancialCategory.class);
    }

    private void stubAuthorizedActiveCategory() {
        stubAuthorizedCategory();
        when(category.getFinancialCategoryId()).thenReturn(CATEGORY_ID);
        when(category.getFamilyId()).thenReturn(FAMILY_ID);
        when(category.getName()).thenReturn("Ăn uống");
        when(category.getAmountOfApproval()).thenReturn(new BigDecimal("1000.000"));
        when(category.getInitialBalance()).thenReturn(BigDecimal.ZERO);
    }

    private void stubAuthorizedCategory() {
        when(categoryRepository.findFamilyId(CATEGORY_ID)).thenReturn(Optional.of(FAMILY_ID));
        when(familyRepository.findForUpdate(FAMILY_ID)).thenReturn(Optional.of(family));
        when(access.requireMember(family, PERSON_ID)).thenReturn(membership);
        when(access.canWrite(membership)).thenReturn(true);
        when(categoryRepository.findById(CATEGORY_ID)).thenReturn(Optional.of(category));
        when(category.getCategoryStatus()).thenReturn(CategoryStatus.ACTIVE);
    }

    private void stubSavedResponse() {
        when(personRepository.findAllById(java.util.List.of(PERSON_ID)))
                .thenReturn(java.util.List.of(Person.builder().personId(PERSON_ID).name("An").build()));
        when(transactionRepository.save(any(Transaction.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void rejectsExpenseAboveRemainingLimitBeforeSaving() {
        stubAuthorizedCategory();
        when(category.getFinancialCategoryId()).thenReturn(CATEGORY_ID);
        when(category.getInitialBalance()).thenReturn(new BigDecimal("1000000"));
        when(transactionRepository.sumAmount(List.of(CATEGORY_ID), TransactionType.EXPENSE, TransactionStatus.APPROVED))
                .thenReturn(new BigDecimal("900000"));
        assertThatThrownBy(() -> service.create(request("100001", TransactionType.EXPENSE), PERSON_ID))
                .isInstanceOf(ApiException.class).hasMessageContaining("Không thể lưu").hasMessageContaining("100.000 đ");
        verify(transactionRepository, never()).save(any(Transaction.class));
        verifyNoInteractions(activityAudit);
    }

    @Test
    void exactRemainingLimitIsAllowedInCurrentCycle() {
        stubAuthorizedActiveCategory();
        stubSavedResponse();
        var start = LocalDateTime.of(2027, 1, 1, 0, 0);
        when(family.budgetStart()).thenReturn(start);
        when(category.getInitialBalance()).thenReturn(new BigDecimal("1000"));
        when(transactionRepository.sumAmountSince(List.of(CATEGORY_ID), TransactionType.EXPENSE,
                TransactionStatus.APPROVED, start)).thenReturn(new BigDecimal("500"));
        var result = service.create(request("500", TransactionType.EXPENSE), PERSON_ID);
        assertThat(result.status()).isEqualTo("APPROVED");
    }

    @Test
    void delayedExpenseUsesOriginalCycle() {
        stubAuthorizedCategory();
        when(category.getFinancialCategoryId()).thenReturn(CATEGORY_ID);
        when(category.getInitialBalance()).thenReturn(new BigDecimal("1000"));
        var start = LocalDateTime.of(2027, 2, 1, 0, 0);
        var earlier = start.minusMonths(1);
        var date = start.minusDays(1);
        when(family.budgetStart()).thenReturn(start);
        when(family.pastBudgetPeriod(date)).thenReturn(new Family.BudgetPeriod(earlier, start));
        when(transactionRepository.sumAmountInPeriod(List.of(CATEGORY_ID), TransactionType.EXPENSE,
                TransactionStatus.APPROVED, earlier, start)).thenReturn(new BigDecimal("950"));
        var request = new TransactionRequests.Create(CATEGORY_ID, "Ăn trưa", new BigDecimal("51"),
                TransactionType.EXPENSE, UUID.randomUUID(), date, PERSON_ID, null);
        assertThatThrownBy(() -> service.create(request, PERSON_ID))
                .isInstanceOf(ApiException.class).hasMessageContaining("50 đ");
        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    void incomeIsNotLimitedBySpendingCap() {
        stubAuthorizedCategory();
        stubDecisionResponse();
        var result = service.create(request("1000000", TransactionType.INCOME), PERSON_ID);
        assertThat(result.status()).isEqualTo("APPROVED");
        verify(transactionRepository, never()).sumAmount(any(), any(), any());
    }

    @Test
    void approvalChecksRemainingLimitAgain() {
        Transaction pending = pendingTransaction(44L);
        stubDecision(pending, true);
        when(category.getFinancialCategoryId()).thenReturn(CATEGORY_ID);
        when(category.getInitialBalance()).thenReturn(new BigDecimal("1000"));
        when(transactionRepository.sumAmount(List.of(CATEGORY_ID), TransactionType.EXPENSE, TransactionStatus.APPROVED))
                .thenReturn(BigDecimal.ONE);
        assertThatThrownBy(() -> service.approve(44L, PERSON_ID))
                .isInstanceOf(ApiException.class).hasMessageContaining("vượt hạn mức");
        assertThat(pending.getTransactionStatus()).isEqualTo(TransactionStatus.PENDING);
        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    void memberExpenseBelowApprovalThresholdIsApprovedAndRoundedToThreeDecimals() {
        stubAuthorizedActiveCategory();
        stubSavedResponse();

        var result = service.create(request("999.9994", TransactionType.EXPENSE), PERSON_ID);

        assertThat(result.status()).isEqualTo(TransactionStatus.APPROVED.name());
        assertThat(result.amount()).isEqualByComparingTo("999.999");
        verify(transactionRepository).save(any(Transaction.class));
    }

    @Test
    void memberExpenseAtApprovalThresholdRemainsPending() {
        stubAuthorizedActiveCategory();
        stubSavedResponse();
        when(access.isOwner(membership)).thenReturn(false);

        var result = service.create(request("1000.000", TransactionType.EXPENSE), PERSON_ID);

        assertThat(result.status()).isEqualTo(TransactionStatus.PENDING.name());
        assertThat(result.amount()).isEqualByComparingTo("1000.000");
    }

    @Test
    void memberExpenseAboveApprovalThresholdRemainsPending() {
        stubAuthorizedActiveCategory();
        stubSavedResponse();
        when(access.isOwner(membership)).thenReturn(false);

        var result = service.create(request("1000.001", TransactionType.EXPENSE), PERSON_ID);

        assertThat(result.status()).isEqualTo(TransactionStatus.PENDING.name());
        assertThat(result.amount()).isEqualByComparingTo("1000.001");
    }

    @Test
    void ownerExpenseAtApprovalThresholdIsApprovedWithoutMemberApproval() {
        stubAuthorizedActiveCategory();
        stubSavedResponse();
        when(access.isOwner(membership)).thenReturn(true);

        var result = service.create(request("1000", TransactionType.EXPENSE), PERSON_ID);

        assertThat(result.status()).isEqualTo(TransactionStatus.APPROVED.name());
    }

    @Test
    void lockedCategoryRejectsNewTransactionWithoutSaving() {
        stubAuthorizedCategory();
        when(category.getCategoryStatus()).thenReturn(CategoryStatus.LOCKED);

        assertThatThrownBy(() -> service.create(request("10", TransactionType.EXPENSE), PERSON_ID))
                .isInstanceOf(ApiException.class);

        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    void offlineRequestForDifferentPersonIsRejectedBeforeRepositoryAccess() {
        var request = new TransactionRequests.Create(CATEGORY_ID, "Ăn trưa", new BigDecimal("10"),
                TransactionType.EXPENSE, UUID.randomUUID(), null, PERSON_ID + 1, null);

        assertThatThrownBy(() -> service.create(request, PERSON_ID))
                .isInstanceOf(ApiException.class);

        verifyNoInteractions(categoryRepository, familyRepository, transactionRepository);
    }

    @Test
    void offlineRetryWithSameKeyAndPayloadReturnsPreviousTransaction() {
        UUID key = UUID.randomUUID();
        Transaction previous = Transaction.builder().transactionId(31L).financialCategoryId(CATEGORY_ID)
                .content("Ăn trưa").rawData("Ăn trưa").amount(new BigDecimal("10.000")).transactionType(TransactionType.EXPENSE)
                .transactionStatus(TransactionStatus.APPROVED).createdPersonId(PERSON_ID).clientRequestId(key).build();
        when(categoryRepository.findFamilyId(CATEGORY_ID)).thenReturn(Optional.of(FAMILY_ID));
        when(familyRepository.findForUpdate(FAMILY_ID)).thenReturn(Optional.of(family));
        when(access.requireMember(family, PERSON_ID)).thenReturn(membership);
        when(access.canWrite(membership)).thenReturn(true);
        when(transactionRepository.findByCreatedPersonIdAndClientRequestId(PERSON_ID, key))
                .thenReturn(Optional.of(previous));
        when(categoryRepository.findById(CATEGORY_ID)).thenReturn(Optional.of(category));
        when(category.getFinancialCategoryId()).thenReturn(CATEGORY_ID);
        when(category.getFamilyId()).thenReturn(FAMILY_ID);
        when(category.getName()).thenReturn("Ăn uống");
        when(personRepository.findAllById(java.util.List.of(PERSON_ID)))
                .thenReturn(java.util.List.of(Person.builder().personId(PERSON_ID).name("An").build()));

        var result = service.create(requestWithKey("10", TransactionType.EXPENSE, key), PERSON_ID);

        assertThat(result.transactionId()).isEqualTo(31L);
        assertThat(result.status()).isEqualTo(TransactionStatus.APPROVED.name());
        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    void offlineRetryWithSameKeyAndDifferentPayloadReturnsConflict() {
        UUID key = UUID.randomUUID();
        Transaction previous = Transaction.builder().transactionId(31L).financialCategoryId(CATEGORY_ID)
                .content("Ăn sáng").rawData("Ăn sáng").amount(new BigDecimal("10.000")).transactionType(TransactionType.EXPENSE)
                .transactionStatus(TransactionStatus.APPROVED).createdPersonId(PERSON_ID).clientRequestId(key).build();
        when(categoryRepository.findFamilyId(CATEGORY_ID)).thenReturn(Optional.of(FAMILY_ID));
        when(familyRepository.findForUpdate(FAMILY_ID)).thenReturn(Optional.of(family));
        when(access.requireMember(family, PERSON_ID)).thenReturn(membership);
        when(access.canWrite(membership)).thenReturn(true);
        when(transactionRepository.findByCreatedPersonIdAndClientRequestId(PERSON_ID, key))
                .thenReturn(Optional.of(previous));

        assertThatThrownBy(() -> service.create(requestWithKey("10", TransactionType.EXPENSE, key), PERSON_ID))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(409));

        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    void memberWithoutApprovalPermissionCannotApprovePendingTransaction() {
        Transaction pending = pendingTransaction(41L);
        stubDecision(pending, false);

        assertThatThrownBy(() -> service.approve(41L, PERSON_ID))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus().value()).isEqualTo(403));

        assertThat(pending.getTransactionStatus()).isEqualTo(TransactionStatus.PENDING);
        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    void authorizedOwnerApprovesPendingTransactionAndPersistsDecision() {
        Transaction pending = pendingTransaction(42L);
        when(category.getInitialBalance()).thenReturn(BigDecimal.ZERO);
        stubDecision(pending, true);
        stubDecisionResponse();

        var result = service.approve(42L, PERSON_ID);

        assertThat(result.status()).isEqualTo(TransactionStatus.APPROVED.name());
        verify(transactionRepository).save(pending);
    }

    @Test
    void authorizedOwnerRejectsPendingTransactionAndPersistsDecision() {
        Transaction pending = pendingTransaction(43L);
        stubDecision(pending, true);
        stubDecisionResponse();

        var result = service.reject(43L, PERSON_ID);

        assertThat(result.status()).isEqualTo(TransactionStatus.REJECTED.name());
        verify(transactionRepository).save(pending);
    }

    private void stubDecision(Transaction transaction, boolean canApprove) {
        when(transactionRepository.findById(transaction.getTransactionId())).thenReturn(Optional.of(transaction));
        when(categoryRepository.findById(CATEGORY_ID)).thenReturn(Optional.of(category));
        when(category.getFamilyId()).thenReturn(FAMILY_ID);
        when(familyRepository.findForUpdate(FAMILY_ID)).thenReturn(Optional.of(family));
        when(access.requireMember(family, PERSON_ID)).thenReturn(membership);
        when(access.canApprove(membership)).thenReturn(canApprove);
    }

    private void stubDecisionResponse() {
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(category.getFinancialCategoryId()).thenReturn(CATEGORY_ID);
        when(category.getName()).thenReturn("Ăn uống");
        when(personRepository.findAllById(java.util.List.of(PERSON_ID)))
                .thenReturn(java.util.List.of(Person.builder().personId(PERSON_ID).name("An").build()));
    }

    private Transaction pendingTransaction(Long transactionId) {
        return Transaction.builder().transactionId(transactionId).financialCategoryId(CATEGORY_ID)
                .content("Ăn trưa").amount(new BigDecimal("1000.000")).transactionType(TransactionType.EXPENSE)
                .transactionStatus(TransactionStatus.PENDING).createdPersonId(PERSON_ID).build();
    }

    private TransactionRequests.Create requestWithKey(String amount, TransactionType type, UUID key) {
        return new TransactionRequests.Create(CATEGORY_ID, " Ăn trưa ", new BigDecimal(amount), type,
                key, null, null, null);
    }

    private TransactionRequests.Create request(String amount, TransactionType type) {
        return new TransactionRequests.Create(CATEGORY_ID, " Ăn trưa ", new BigDecimal(amount),
                type, null, null, null, null);
    }
}
