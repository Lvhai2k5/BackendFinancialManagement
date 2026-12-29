package ute.fit.financemanagement.repository;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ute.fit.financemanagement.entity.Notification;

public interface NotificationRepository extends JpaRepository<Notification, Long> {
    @Query("select n from Notification n join n.recipients r where r.personId = :personId "
            + "order by n.createdAt desc, n.notificationId desc")
    List<Notification> findForPerson(@Param("personId") Long personId);
}
