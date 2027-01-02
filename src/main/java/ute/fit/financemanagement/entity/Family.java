package ute.fit.financemanagement.entity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import ute.fit.financemanagement.enums.FamilyMemberRole;
import ute.fit.financemanagement.enums.FamilyPermission;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Family {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long familyId;

    @Column(nullable = false)
    private String name;

    private static final ZoneId BUDGET_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private Integer monthlyResetDay;
    private LocalDate firstResetDate;
    private LocalDate previousResetDate;

    private UUID inviteVersion = UUID.randomUUID();

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "familyId", nullable = false)
    private List<Membership> memberships = new ArrayList<>();

    private Family(String name, Long ownerPersonId) {
        this.name = name;
        this.memberships.add(new Membership(ownerPersonId, FamilyMemberRole.OWNER,
                List.of(FamilyPermission.values())));
    }

    public static Family create(String name, Long ownerPersonId) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Tên gia đình không được để trống");
        }
        if (ownerPersonId == null) {
            throw new IllegalArgumentException("Gia đình phải có Owner");
        }
        return new Family(name, ownerPersonId);
    }

    /** Lịch mới chỉ áp dụng từ lần đặt lại kế tiếp. Giữ mốc cũ khi đổi lịch hoặc tắt. */
    public void configureMonthlyReset(Integer day, LocalDate today) {
        if (day != null && (day < 1 || day > 31)) {
            throw new IllegalArgumentException("Ngày đặt lại phải từ 1 đến 31");
        }
        if (Objects.equals(monthlyResetDay, day)) {
            return;
        }
        previousResetDate = budgetStartDate(today);
        monthlyResetDay = day;
        firstResetDate = nextResetDate(today);
    }

    public LocalDate nextResetDate(LocalDate today) {
        if (monthlyResetDay == null) {
            return null;
        }
        YearMonth month = YearMonth.from(today);
        LocalDate date = resetDate(month);
        return date.isAfter(today) ? date : resetDate(month.plusMonths(1));
    }

    public LocalDate budgetStartDate(LocalDate today) {
        if (firstResetDate == null || today.isBefore(firstResetDate)) {
            return previousResetDate;
        }
        YearMonth month = YearMonth.from(today);
        LocalDate date = resetDate(month);
        return date.isAfter(today) ? resetDate(month.minusMonths(1)) : date;
    }

    private LocalDate resetDate(YearMonth month) {
        return month.atDay(Math.min(monthlyResetDay, month.lengthOfMonth()));
    }

    public static LocalDate budgetToday() {
        return LocalDate.now(BUDGET_ZONE);
    }

    /** createdAt được lưu theo giờ hệ thống của JVM. */
    public LocalDateTime budgetStart() {
        LocalDate date = budgetStartDate(budgetToday());
        return systemMidnight(date);
    }

    public record BudgetPeriod(LocalDateTime start, LocalDateTime end) {}

    public BudgetPeriod pastBudgetPeriod(LocalDateTime occurredAt) {
        LocalDate date = occurredAt.atZone(ZoneId.systemDefault())
                .withZoneSameInstant(BUDGET_ZONE).toLocalDate();
        if (firstResetDate != null && !date.isBefore(firstResetDate)) {
            return new BudgetPeriod(systemMidnight(budgetStartDate(date)), systemMidnight(nextResetDate(date)));
        }
        if (previousResetDate != null && date.isBefore(previousResetDate)) {
            return new BudgetPeriod(null, systemMidnight(previousResetDate));
        }
        return new BudgetPeriod(systemMidnight(previousResetDate), systemMidnight(firstResetDate));
    }

    private static LocalDateTime systemMidnight(LocalDate date) {
        return date == null ? null : date.atStartOfDay(BUDGET_ZONE)
                .withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
    }

    public List<Membership> getMemberships() {
        return Collections.unmodifiableList(memberships);
    }

    public void addMember(Long personId, List<FamilyPermission> permissions) {
        if (findMembership(personId) != null) {
            throw new IllegalStateException("Người này đã là thành viên của gia đình");
        }
        memberships.add(new Membership(personId, FamilyMemberRole.MEMBER, permissions));
    }

    public void removeMember(Long personId) {
        Membership target = requireMembership(personId);
        if (target.isOwner() && countOwners() == 1) {
            throw new IllegalStateException("Gia đình phải luôn có ít nhất 1 Owner");
        }
        memberships.remove(target);
        rotateInviteVersion();
    }

    public void transferOwnership(Long ownerId, Long successorId) {
        Membership owner = requireMembership(ownerId);
        Membership successor = requireMembership(successorId);
        if (!owner.isOwner() || successor.isOwner() || countOwners() != 1) {
            throw new IllegalStateException("Không thể chuyển vai trò Chủ hộ");
        }
        successor.changeRole(FamilyMemberRole.OWNER);
        owner.changeRole(FamilyMemberRole.MEMBER);
        owner.replacePermissions(List.of(FamilyPermission.READ, FamilyPermission.WRITE));
        rotateInviteVersion();
    }

    public void changeFamilyMemberRole(Long personId, FamilyMemberRole newRole) {
        Membership target = requireMembership(personId);
        if (target.isOwner() && newRole != FamilyMemberRole.OWNER && countOwners() == 1) {
            throw new IllegalStateException("Gia đình phải luôn có ít nhất 1 Owner");
        }
        target.changeRole(newRole);
    }

    public void adjustPermission(Long personId, List<FamilyPermission> permissions) {
        requireMembership(personId).replacePermissions(permissions);
    }

    public FinancialCategory createFinancialCategory(String name, String description,
                                                     BigDecimal initialBalance,
                                                     BigDecimal amountOfWarning,
                                                     BigDecimal amountOfEmergency,
                                                     BigDecimal amountOfApproval) {
        if (familyId == null) {
            throw new IllegalStateException("Gia đình phải được lưu trước khi tạo danh mục");
        }
        return FinancialCategory.create(familyId, name, description, initialBalance,
                amountOfWarning, amountOfEmergency, amountOfApproval);
    }

    private Membership findMembership(Long personId) {
        return memberships.stream()
                .filter(m -> m.getPersonId().equals(personId))
                .findFirst()
                .orElse(null);
    }

    private Membership requireMembership(Long personId) {
        Membership m = findMembership(personId);
        if (m == null) {
            throw new IllegalArgumentException("Người này không thuộc gia đình");
        }
        return m;
    }

    private long countOwners() {
        return memberships.stream().filter(Membership::isOwner).count();
    }

    private void rotateInviteVersion() {
        inviteVersion = UUID.randomUUID();
    }
}
