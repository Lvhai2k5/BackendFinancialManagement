package ute.fit.financemanagement.service.impl;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ute.fit.financemanagement.dto.request.FamilyRequests;
import ute.fit.financemanagement.dto.response.FamilyResponses;
import ute.fit.financemanagement.dto.response.OverviewResponse;
import ute.fit.financemanagement.dto.response.TransactionResponse;
import ute.fit.financemanagement.entity.Account;
import ute.fit.financemanagement.entity.Family;
import ute.fit.financemanagement.enums.FamilyMemberRole;
import ute.fit.financemanagement.repository.AccountRepository;
import ute.fit.financemanagement.entity.FinancialCategory;
import ute.fit.financemanagement.entity.Membership;
import ute.fit.financemanagement.entity.Person;
import ute.fit.financemanagement.entity.Notification;
import ute.fit.financemanagement.enums.NotificationType;
import ute.fit.financemanagement.repository.NotificationRepository;
import ute.fit.financemanagement.entity.Transaction;
import ute.fit.financemanagement.enums.CategoryStatus;
import ute.fit.financemanagement.enums.FamilyPermission;
import ute.fit.financemanagement.enums.TransactionStatus;
import ute.fit.financemanagement.enums.TransactionType;
import ute.fit.financemanagement.exception.ApiException;
import ute.fit.financemanagement.repository.FamilyRepository;
import ute.fit.financemanagement.repository.FinancialCategoryRepository;
import ute.fit.financemanagement.repository.PersonRepository;
import ute.fit.financemanagement.repository.TransactionRepository;
import ute.fit.financemanagement.service.FamilyAccess;
import ute.fit.financemanagement.service.FamilyService;

@Service
@RequiredArgsConstructor
public class FamilyServiceImpl implements FamilyService {

    private static final String CODE_PREFIX = "#FN-";

    private final FamilyRepository familyRepository;
    private final FinancialCategoryRepository categoryRepository;
    private final TransactionRepository transactionRepository;
    private final PersonRepository personRepository;
    private final AccountRepository accountRepository;
    private final NotificationRepository notificationRepository;
    private final FamilyAccess access;

    @Override
    @Transactional(readOnly = true)
    public List<FamilyResponses.Summary> listMine(Long personId) {
        return familyRepository.findAllByMember(personId).stream()
                .filter(family -> access.canRead(access.requireMember(family, personId)))
                .map(f -> summary(f, personId))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public FamilyResponses.Detail detail(Long familyId, Long personId) {
        Family family = access.requireFamily(familyId);
        Membership membership = access.requireMember(family, personId);
        if (!access.canRead(membership)) {
            throw ApiException.forbidden("Bạn không có quyền xem gia đình này");
        }
        return detailOf(family, personId);
    }

    @Override
    @Transactional(readOnly = true)
    public OverviewResponse overview(Long familyId, Long personId) {
        Family family = access.requireFamily(familyId);
        Membership membership = access.requireMember(family, personId);
        if (!access.canRead(membership)) {
            throw ApiException.forbidden("Bạn không có quyền xem gia đình này");
        }

        List<FinancialCategory> categories = categoryRepository
                .findByFamilyIdOrderByFinancialCategoryId(familyId);
        List<Long> categoryIds = ids(categories);
        LocalDateTime start = family.budgetStart();
        BigDecimal income = sum(categoryIds, TransactionType.INCOME, start);
        BigDecimal expense = sum(categoryIds, TransactionType.EXPENSE, start);
        BigDecimal initialBalance = categories.stream().map(FinancialCategory::getInitialBalance)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        List<OverviewResponse.CategoryProgress> progress = categories.stream().map(category -> {
            BigDecimal spent = spent(category.getFinancialCategoryId(), start);
            BigDecimal limit = category.getInitialBalance();
            BigDecimal percent = limit.signum() == 0 ? BigDecimal.ZERO
                    : spent.multiply(BigDecimal.valueOf(100))
                            .divide(limit, 2, RoundingMode.HALF_UP);
            int allocationPercent = initialBalance.signum() == 0 ? 0
                    : limit.multiply(BigDecimal.valueOf(100))
                            .divide(initialBalance, 0, RoundingMode.HALF_UP).intValue();
            return new OverviewResponse.CategoryProgress(category.getFinancialCategoryId(),
                    category.getName(), spent, limit, percent, category.getCategoryStatus().name(),
                    allocationPercent, category.getAmountOfWarning(), category.getAmountOfEmergency());
        }).toList();

        List<TransactionResponse> recent = categoryIds.isEmpty() ? Collections.emptyList()
                : overviewTransactions(transactionRepository
                        .findTop10ByFinancialCategoryIdInAndTransactionStatusOrderByCreatedAtDescTransactionIdDesc(
                                categoryIds, TransactionStatus.APPROVED), categories);
        return new OverviewResponse(familyId, initialBalance.add(income).subtract(expense),
                income, expense, progress, recent);
    }

    @Override
    @Transactional
    public FamilyResponses.Detail updateMonthlyReset(Long familyId, FamilyRequests.UpdateMonthlyReset request,
                                                     Long personId) {
        Family family = familyRepository.findForUpdate(familyId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy gia đình"));
        access.requireOwner(family, personId);
        family.configureMonthlyReset(request.day(), Family.budgetToday());
        return detailOf(family, personId);
    }

    @Override
    @Transactional
    public FamilyResponses.Detail create(FamilyRequests.CreateFamily request, Long personId) {
        Family family = familyRepository.save(Family.create(request.name().trim(), personId));
        return detailOf(family, personId);
    }

    @Override
    @Transactional
    public FamilyResponses.Detail join(FamilyRequests.JoinFamily request, Long personId) {
        Family family = access.requireFamily(parseCode(request.code()));
        if (family.getMemberships().stream().anyMatch(m -> m.getPersonId().equals(personId))) {
            throw ApiException.conflict("Bạn đã là thành viên của gia đình này");
        }
        family.addMember(personId, List.of(FamilyPermission.READ, FamilyPermission.WRITE));
        familyRepository.save(family);
        notifyMembership(family, personId, personId, true);
        return detailOf(family, personId);
    }

    @Override
    @Transactional
    public FamilyResponses.Detail addMember(Long familyId, FamilyRequests.AddMember request, Long personId) {
        Family family = access.requireFamily(familyId);
        access.requireOwner(family, personId);
        Long memberId = resolveMemberId(request);
        if (family.getMemberships().stream().anyMatch(m -> m.getPersonId().equals(memberId))) {
            throw ApiException.conflict("Người này đã là thành viên của gia đình");
        }
        family.addMember(memberId, List.of(FamilyPermission.READ, FamilyPermission.WRITE));
        familyRepository.save(family);
        notifyMembership(family, personId, memberId, true);
        return detailOf(family, personId);
    }

    /** Tìm người cần thêm: ưu tiên email, không có thì dùng tên đăng nhập. */
    private Long resolveMemberId(FamilyRequests.AddMember request) {
        String email = request.email() == null ? "" : request.email().trim();
        String username = request.username() == null ? "" : request.username().trim();
        if (!email.isEmpty()) {
            return personRepository.findByEmailIgnoreCase(email)
                    .map(Person::getPersonId)
                    .orElseThrow(() -> ApiException.notFound("Không tìm thấy tài khoản FinNest với email này"));
        }
        if (!username.isEmpty()) {
            return accountRepository.findByUsernameIgnoreCase(username)
                    .map(Account::getPersonId)
                    .orElseThrow(() -> ApiException.notFound("Không tìm thấy tài khoản FinNest này"));
        }
        throw ApiException.badRequest("Vui lòng nhập email của người cần thêm");
    }

    @Override
    @Transactional
    public FamilyResponses.Detail removeMember(Long familyId, Long memberId, Long personId) {
        Family family = access.requireFamily(familyId);
        access.requireOwner(family, personId);
        Membership target = requireTarget(family, memberId);
        if (access.isOwner(target)) {
            throw ApiException.badRequest("Không thể xóa Chủ hộ. Hãy chuyển vai trò Chủ hộ trước.");
        }
        family.removeMember(memberId);
        familyRepository.save(family);
        notifyMembership(family, personId, memberId, false);
        return detailOf(family, personId);
    }

    @Override
    @Transactional
    public FamilyResponses.Detail updatePermissions(Long familyId, Long memberId,
                                                    FamilyRequests.UpdatePermissions request, Long personId) {
        Family family = access.requireFamily(familyId);
        access.requireOwner(family, personId);
        if (access.isOwner(requireTarget(family, memberId))) {
            throw ApiException.badRequest("Chủ hộ luôn có đầy đủ quyền.");
        }
        family.adjustPermission(memberId, request.permissions().stream().distinct().toList());
        familyRepository.save(family);
        return detailOf(family, personId);
    }

    @Override
    @Transactional
    public FamilyResponses.Detail transferOwnership(Long familyId, Long memberId, Long personId) {
        Family family = access.requireFamily(familyId);
        access.requireOwner(family, personId);
        if (access.isOwner(requireTarget(family, memberId))) {
            throw ApiException.badRequest("Người này đã là Chủ hộ.");
        }
        family.transferOwnership(personId, memberId);
        familyRepository.save(family);
        return detailOf(family, personId);
    }

    private void notifyMembership(Family family, Long actorId, Long memberId, boolean added) {
        String name = personRepository.findById(memberId).map(Person::getName).orElse("Thành viên");
        String action = added ? " đã tham gia gia đình " : " đã rời khỏi gia đình ";
        Notification event = new Notification(added ? "Thành viên mới" : "Thay đổi thành viên",
                name + action + family.getName() + ".",
                added ? NotificationType.ADDED_MEMBER : NotificationType.REMOVED_MEMBER,
                actorId, family.getFamilyId(), null, null, null);
        family.getMemberships().stream().map(Membership::getPersonId)
                .filter(id -> !id.equals(actorId)).forEach(event::addRecipient);
        if (!memberId.equals(actorId) && event.getRecipients().stream()
                .noneMatch(recipient -> recipient.getPersonId().equals(memberId))) {
            event.addRecipient(memberId);
        }
        if (!event.getRecipients().isEmpty()) notificationRepository.save(event);
    }

    private Membership requireTarget(Family family, Long memberId) {
        return family.getMemberships().stream()
                .filter(m -> m.getPersonId().equals(memberId))
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("Thành viên không thuộc gia đình này"));
    }

    @Override
    @Transactional
    public FamilyResponses.Category createCategory(Long familyId, FamilyRequests.CreateCategory request,
                                                   Long personId) {
        // Serialize the duplicate check and insert for this family.
        Family family = familyRepository.findForUpdate(familyId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy gia đình"));
        access.requireOwner(family, personId);
        String name = request.name().trim();
        if (categoryRepository.existsByFamilyIdAndNameIgnoreCase(familyId, name)) {
            throw ApiException.conflict("Tên danh mục đã tồn tại trong gia đình này");
        }
        FinancialCategory category = categoryRepository.save(family.createFinancialCategory(
                name, request.description(),
                money(request.initialBalance()), money(request.amountOfWarning()),
                money(request.amountOfEmergency()), money(request.amountOfApproval())));
        return categoryResponse(category, BigDecimal.ZERO, 100);
    }

    @Override
    @Transactional
    public FamilyResponses.Category updateThreshold(Long categoryId, FamilyRequests.UpdateThreshold request,
                                                    Long personId) {
        FinancialCategory category = requireCategoryAsOwner(categoryId, personId);
        LocalDateTime start = access.requireFamily(category.getFamilyId()).budgetStart();
        category.modifyThreshold(money(request.amountOfWarning()), money(request.amountOfEmergency()),
                money(request.amountOfApproval()));
        categoryRepository.save(category);
        return categoryResponse(category, spent(category.getFinancialCategoryId(), start), 0);
    }

    @Override
    @Transactional
    public FamilyResponses.Category setLocked(Long categoryId, boolean locked, Long personId) {
        FinancialCategory category = requireCategoryAsOwner(categoryId, personId);
        LocalDateTime start = access.requireFamily(category.getFamilyId()).budgetStart();
        if (locked) {
            category.lockCategory();
        } else {
            category.unlockCategory();
        }
        categoryRepository.save(category);
        return categoryResponse(category, spent(category.getFinancialCategoryId(), start), 0);
    }

    // ---------- helpers ----------

    private FinancialCategory requireCategoryAsOwner(Long categoryId, Long personId) {
        FinancialCategory category = categoryRepository.findById(categoryId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy danh mục tài chính"));
        access.requireOwner(access.requireFamily(category.getFamilyId()), personId);
        return category;
    }

    private FamilyResponses.Summary summary(Family family, Long personId) {
        List<FinancialCategory> categories = categoryRepository
                .findByFamilyIdOrderByFinancialCategoryId(family.getFamilyId());
        return new FamilyResponses.Summary(family.getFamilyId(), code(family), family.getName(),
                roleOf(family, personId), totalBudget(family, categories), categories.size(), members(family));
    }

    private FamilyResponses.Detail detailOf(Family family, Long personId) {
        List<FinancialCategory> categories = categoryRepository
                .findByFamilyIdOrderByFinancialCategoryId(family.getFamilyId());
        List<Long> ids = ids(categories);
        LocalDateTime start = family.budgetStart();
        BigDecimal income = sum(ids, TransactionType.INCOME, start);
        BigDecimal expense = sum(ids, TransactionType.EXPENSE, start);

        BigDecimal totalLimit = categories.stream().map(FinancialCategory::getInitialBalance)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<FamilyResponses.Category> categoryResponses = new ArrayList<>();
        for (FinancialCategory c : categories) {
            int percent = totalLimit.signum() == 0 ? 0
                    : c.getInitialBalance().multiply(BigDecimal.valueOf(100))
                    .divide(totalLimit, 0, RoundingMode.HALF_UP).intValue();
            categoryResponses.add(categoryResponse(c, spent(c.getFinancialCategoryId(), start), percent));
        }
        return new FamilyResponses.Detail(family.getFamilyId(), code(family), family.getName(),
                roleOf(family, personId), totalLimit.add(income).subtract(expense), 0.0, "",
                members(family), categoryResponses, income, expense,
                access.requireMember(family, personId).getPermissions().stream().map(Enum::name).toList(),
                family.getMonthlyResetDay(), family.nextResetDate(Family.budgetToday()));
    }

    private FamilyResponses.Category categoryResponse(FinancialCategory c, BigDecimal spent, int percent) {
        return new FamilyResponses.Category(c.getFinancialCategoryId(), c.getName(), percent, spent,
                c.getInitialBalance(), c.getCategoryStatus().name(), c.getAmountOfWarning(),
                c.getAmountOfEmergency(), c.getAmountOfApproval());
    }

    private List<TransactionResponse> overviewTransactions(List<Transaction> rows,
                                                           List<FinancialCategory> categories) {
        Map<Long, FinancialCategory> categoryById = categories.stream()
                .collect(Collectors.toMap(FinancialCategory::getFinancialCategoryId, Function.identity()));
        Map<Long, String> personNames = personRepository
                .findAllById(rows.stream().map(Transaction::getCreatedPersonId).distinct().toList())
                .stream().collect(Collectors.toMap(Person::getPersonId, Person::getName));
        return rows.stream().map(transaction -> {
            FinancialCategory category = categoryById.get(transaction.getFinancialCategoryId());
            return new TransactionResponse(transaction.getTransactionId(), transaction.getContent(),
                    transaction.getAmount(), transaction.getTransactionType().name(),
                    transaction.getTransactionStatus().name(), transaction.getFinancialCategoryId(),
                    category == null ? "" : category.getName(),
                    category == null ? null : category.getFamilyId(), transaction.getCreatedPersonId(),
                    personNames.getOrDefault(transaction.getCreatedPersonId(), "?"),
                    transaction.getCreatedAt());
        }).toList();
    }

    private BigDecimal sum(List<Long> ids, TransactionType type, LocalDateTime start) {
        if (ids.isEmpty()) {
            return BigDecimal.ZERO;
        }
        return start == null
                ? transactionRepository.sumAmount(ids, type, TransactionStatus.APPROVED)
                : transactionRepository.sumAmountSince(ids, type, TransactionStatus.APPROVED, start);
    }

    private BigDecimal spent(Long categoryId, LocalDateTime start) {
        return sum(List.of(categoryId), TransactionType.EXPENSE, start);
    }

    private BigDecimal totalBudget(Family family, List<FinancialCategory> categories) {
        List<Long> ids = ids(categories);
        LocalDateTime start = family.budgetStart();
        BigDecimal limit = categories.stream().map(FinancialCategory::getInitialBalance)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return limit
                .add(sum(ids, TransactionType.INCOME, start))
                .subtract(sum(ids, TransactionType.EXPENSE, start));
    }

    private List<FamilyResponses.Member> members(Family family) {
        Map<Long, Person> persons = personRepository
                .findAllById(family.getMemberships().stream().map(Membership::getPersonId).toList())
                .stream().collect(Collectors.toMap(Person::getPersonId, Function.identity()));
        return family.getMemberships().stream()
                .map(m -> new FamilyResponses.Member(m.getPersonId(),
                        persons.containsKey(m.getPersonId()) ? persons.get(m.getPersonId()).getName() : "?",
                        m.getFamilyMemberRole().name(),
                        m.getPermissions().stream().map(Enum::name).toList()))
                .toList();
    }

    private String roleOf(Family family, Long personId) {
        return access.requireMember(family, personId).getFamilyMemberRole().name();
    }

    private static List<Long> ids(Collection<FinancialCategory> categories) {
        return categories.stream().map(FinancialCategory::getFinancialCategoryId).toList();
    }

    static String code(Family family) {
        return CODE_PREFIX + family.getFamilyId();
    }

    private static Long parseCode(String code) {
        String digits = code.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) {
            throw ApiException.badRequest("Mã gia đình không hợp lệ");
        }
        return Long.valueOf(digits);
    }

    /** Làm tròn 3 chữ số thập phân ngay khi vào entity (TECH-ORM.md mục 3). */
    private static BigDecimal money(BigDecimal value) {
        return value.setScale(3, RoundingMode.HALF_UP);
    }
}
