package ute.fit.financemanagement.entity;

import java.io.Serializable;
import java.time.LocalDateTime;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@IdClass(NotificationRead.Key.class)
@Getter
@NoArgsConstructor
public class NotificationRead {
    @Id private Long personId;
    @Id private Long notificationId;
    private LocalDateTime readAt;

    public NotificationRead(Long personId, Long notificationId) {
        this.personId = personId;
        this.notificationId = notificationId;
        this.readAt = LocalDateTime.now();
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {
        private Long personId;
        private Long notificationId;
    }
}
