package ute.fit.financemanagement.repository;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import ute.fit.financemanagement.entity.NotificationRead;

public interface NotificationReadRepository extends JpaRepository<NotificationRead, NotificationRead.Key> {
    List<NotificationRead> findByPersonId(Long personId);
}
