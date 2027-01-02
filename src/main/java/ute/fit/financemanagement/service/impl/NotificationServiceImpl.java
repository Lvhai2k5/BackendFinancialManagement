package ute.fit.financemanagement.service.impl;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ute.fit.financemanagement.dto.response.NotificationResponse;
import ute.fit.financemanagement.entity.Family;
import ute.fit.financemanagement.entity.FinancialCategory;
import ute.fit.financemanagement.entity.Person;
import ute.fit.financemanagement.entity.Transaction;
import ute.fit.financemanagement.entity.NotificationRead;
import ute.fit.financemanagement.enums.TransactionStatus;
import ute.fit.financemanagement.enums.TransactionType;
import ute.fit.financemanagement.repository.FamilyRepository;
import ute.fit.financemanagement.repository.FinancialCategoryRepository;
import ute.fit.financemanagement.repository.PersonRepository;
import ute.fit.financemanagement.repository.NotificationRepository;
import ute.fit.financemanagement.repository.NotificationReadRepository;
import ute.fit.financemanagement.exception.ApiException;
import ute.fit.financemanagement.repository.TransactionRepository;
import ute.fit.financemanagement.service.FamilyAccess;
import ute.fit.financemanagement.service.NotificationService;

@Service
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {

    /** Cộng vào categoryId để id cảnh báo hạn mức không trùng id giao dịch cần duyệt. */
    private static final long WARNING_ID_OFFSET = 1_000_000_000L;
    private static final long TRANSACTION_ID_OFFSET = 2_000_000_000_000L;

    private final FamilyRepository familyRepository;
    private final FinancialCategoryRepository categoryRepository;
    private final TransactionRepository transactionRepository;
    private final PersonRepository personRepository;
    private final NotificationRepository notificationRepository;
    private final NotificationReadRepository readRepository;
    private final FamilyAccess access;

    private static long warningId(long categoryId, LocalDateTime start) {
        if (start == null) {
            return WARNING_ID_OFFSET + categoryId;
        }
        // Mỗi kỳ có trạng thái đã đọc riêng.
        return 3_000_000_000_000L + start.toLocalDate().toEpochDay() * WARNING_ID_OFFSET + categoryId;
    }

    private record TimedNotification(NotificationResponse response, LocalDateTime createdAt) {}

    @Override
    @Transactional(readOnly = true)
    public List<NotificationResponse> listMine(Long personId) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime monthStart = now.toLocalDate().withDayOfMonth(1).atStartOfDay();
        LocalDateTime monthEnd = monthStart.plusMonths(1);
        List<TimedNotification> result = new ArrayList<>();
        notificationRepository.findForPerson(personId).stream()
                .filter(n -> inMonth(n.getCreatedAt(), monthStart, monthEnd))
                .forEach(n -> result.add(new TimedNotification(
                        new NotificationResponse(-n.getNotificationId(), "FAMILY_ACTIVITY", n.getTitle(),
                                n.getContent(), ago(n.getCreatedAt()), false, n.getFamilyId(), n.getTransactionId()),
                        n.getCreatedAt())));
        for (Family family : familyRepository.findAllByMember(personId)) {
            var membership = access.requireMember(family, personId);
            if (!access.canRead(membership)) {
                continue;
            }
            boolean canApprove = access.canApprove(membership);
            List<FinancialCategory> categories = categoryRepository
                    .findByFamilyIdOrderByFinancialCategoryId(family.getFamilyId());
            if (categories.isEmpty()) {
                continue;
            }
            List<Long> ids = categories.stream().map(FinancialCategory::getFinancialCategoryId).toList();
            List<Transaction> approved = transactionRepository
                    .findByFinancialCategoryIdInAndTransactionStatusAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
                            ids, TransactionStatus.APPROVED, monthStart, monthEnd);
            Map<Long, String> approvedNames = personRepository
                    .findAllById(approved.stream().map(Transaction::getCreatedPersonId).distinct().toList())
                    .stream().collect(Collectors.toMap(Person::getPersonId, Person::getName));
            for (Transaction t : approved) {
                String actor = lastWord(approvedNames.getOrDefault(t.getCreatedPersonId(), "Thành viên"));
                result.add(new TimedNotification(new NotificationResponse(TRANSACTION_ID_OFFSET + t.getTransactionId(),
                        "TRANSACTION_ACTIVITY", "Giao dịch mới",
                        actor + " đã ghi nhận giao dịch \"" + t.getContent() + "\" "
                                + money(t.getAmount()) + " trong " + family.getName() + ".",
                        ago(t.getCreatedAt()), false, family.getFamilyId(), t.getTransactionId()), t.getCreatedAt()));
            }

            List<Transaction> pending = transactionRepository
                    .findByFinancialCategoryIdInAndTransactionStatusIn(ids,
                            List.of(TransactionStatus.PENDING, TransactionStatus.REVIEW));
            if (canApprove) {
                Map<Long, String> names = personRepository
                        .findAllById(pending.stream().map(Transaction::getCreatedPersonId).distinct().toList())
                        .stream().collect(Collectors.toMap(Person::getPersonId, Person::getName));
                for (Transaction t : pending) {
                    if (!inMonth(t.getCreatedAt(), monthStart, monthEnd)) continue;
                    result.add(new TimedNotification(new NotificationResponse(t.getTransactionId(), "APPROVAL_REQUEST",
                            "Giao dịch cần duyệt",
                            lastWord(names.getOrDefault(t.getCreatedPersonId(), "Thành viên"))
                                    + " vừa tạo giao dịch \"" + t.getContent() + "\" "
                                    + money(t.getAmount()) + ", vượt hạn mức cần chấp thuận.",
                            ago(t.getCreatedAt()), true, family.getFamilyId(), t.getTransactionId()), t.getCreatedAt()));
                }
            } else {
                for (Transaction t : pending) {
                    if (!inMonth(t.getCreatedAt(), monthStart, monthEnd)) continue;
                    if (personId.equals(t.getCreatedPersonId())) {
                        result.add(new TimedNotification(new NotificationResponse(TRANSACTION_ID_OFFSET + t.getTransactionId(),
                                "TRANSACTION_ACTIVITY", "Giao dịch chờ duyệt",
                                "Giao dịch \"" + t.getContent() + "\" " + money(t.getAmount())
                                        + " trong " + family.getName() + " đang chờ phê duyệt.",
                                ago(t.getCreatedAt()), false, family.getFamilyId(), t.getTransactionId()), t.getCreatedAt()));
                    }
                }
            }
            LocalDateTime start = family.budgetStart();
            for (FinancialCategory c : categories) {
                List<Long> categoryId = List.of(c.getFinancialCategoryId());
                BigDecimal spent = start == null
                        ? transactionRepository.sumAmount(categoryId, TransactionType.EXPENSE, TransactionStatus.APPROVED)
                        : transactionRepository.sumAmountSince(categoryId, TransactionType.EXPENSE,
                                TransactionStatus.APPROVED, start);
                if (c.getInitialBalance().signum() > 0 && spent.signum() > 0
                        && spent.multiply(BigDecimal.valueOf(100))
                        .compareTo(c.getInitialBalance().multiply(BigDecimal.valueOf(80))) >= 0) {
                    double percent = spent.doubleValue() * 100 / c.getInitialBalance().doubleValue();
                    result.add(new TimedNotification(new NotificationResponse(warningId(c.getFinancialCategoryId(), start),
                            "THRESHOLD_WARNING", "Cảnh báo hạn mức hũ",
                            "Hũ " + c.getName() + " đã đạt " + String.format(Locale.US, "%.1f", percent)
                                    + "% định mức. Hãy cân nhắc các khoản chi sắp tới.",
                            "Hiện tại", false, family.getFamilyId(), null), now));
                }
            }
        }
        var readIds = readRepository.findByPersonId(personId).stream()
                .map(NotificationRead::getNotificationId).collect(Collectors.toSet());
        return result.stream()
                .sorted(Comparator.comparing(TimedNotification::createdAt).reversed()
                        .thenComparing(n -> n.response().id(), Comparator.reverseOrder()))
                .map(TimedNotification::response)
                .map(n -> new NotificationResponse(n.id(), n.kind(), n.title(), n.message(),
                n.timeLabel(), n.actionable(), n.familyId(), n.transactionId(), readIds.contains(n.id())))
                .toList();
    }

    @Override
    @Transactional
    public void markRead(Long personId, Long notificationId) {
        if (listMine(personId).stream().noneMatch(n -> n.id().equals(notificationId))) {
            throw ApiException.notFound("Không tìm thấy thông báo.");
        }
        readRepository.save(new NotificationRead(personId, notificationId));
    }

    private static boolean inMonth(LocalDateTime time, LocalDateTime start, LocalDateTime end) {
        return time != null && !time.isBefore(start) && time.isBefore(end);
    }

    private static String ago(LocalDateTime time) {
        if (time == null) {
            return "";
        }
        long minutes = Duration.between(time, LocalDateTime.now()).toMinutes();
        if (minutes < 1) {
            return "Vừa xong";
        }
        if (minutes < 60) {
            return minutes + " phút trước";
        }
        if (minutes < 24 * 60) {
            return minutes / 60 + " giờ trước";
        }
        return minutes / (24 * 60) + " ngày trước";
    }

    private static String money(BigDecimal amount) {
        DecimalFormat df = new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(Locale.GERMANY));
        return df.format(amount) + " đ";
    }

    private static String lastWord(String name) {
        String[] parts = name.trim().split("\\s+");
        return parts[parts.length - 1];
    }
}
