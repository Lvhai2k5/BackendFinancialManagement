package ute.fit.financemanagement.entity;

import java.io.Serializable;
import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@IdClass(Recipient.RecipientId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Recipient {

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "notificationId", nullable = false)
    private Notification notification;

    @Id
    @Column(nullable = false)
    private Long personId;

    private LocalDateTime readTime;

    Recipient(Notification notification, Long personId) {
        this.notification = notification;
        this.personId = personId;
    }

    public Long getNotificationId() {
        return notification.getNotificationId();
    }

    public void markAsRead() {
        if (readTime == null) {
            readTime = LocalDateTime.now();
        }
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class RecipientId implements Serializable {
        private Long notification;
        private Long personId;
    }
}
