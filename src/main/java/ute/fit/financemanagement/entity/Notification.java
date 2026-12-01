package ute.fit.financemanagement.entity;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import ute.fit.financemanagement.enums.NotificationType;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long notificationId;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private NotificationType notificationType;

    private Long senderId;
    private Long familyId;
    private Long financialCategoryId;
    private Long transactionId;
    private Long supportTicketId;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @OneToMany(mappedBy = "notification", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Recipient> recipients = new ArrayList<>();

    public Notification(String title, String content, NotificationType notificationType, Long senderId,
                        Long familyId, Long financialCategoryId, Long transactionId, Long supportTicketId) {
        if (title == null || title.isBlank() || content == null || content.isBlank()
                || notificationType == null) {
            throw new IllegalArgumentException("Tiêu đề, nội dung và loại thông báo không được để trống");
        }
        this.title = title;
        this.content = content;
        this.notificationType = notificationType;
        this.senderId = senderId;
        this.familyId = familyId;
        this.financialCategoryId = financialCategoryId;
        this.transactionId = transactionId;
        this.supportTicketId = supportTicketId;
        this.createdAt = LocalDateTime.now();
    }

    public List<Recipient> getRecipients() {
        return Collections.unmodifiableList(recipients);
    }

    public void addRecipient(Long personId) {
        if (personId == null) {
            throw new IllegalArgumentException("Người nhận không được để trống");
        }
        if (recipients.stream().anyMatch(recipient -> recipient.getPersonId().equals(personId))) {
            throw new IllegalArgumentException("Người này đã có trong danh sách nhận thông báo");
        }
        recipients.add(new Recipient(this, personId));
    }
}
