package az.freight.support;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SupportTicketRepository extends JpaRepository<SupportTicket, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from SupportTicket t where t.id = :id")
    Optional<SupportTicket> findForUpdate(@Param("id") Long id);

    @Query("select t from SupportTicket t where t.customerId = :c and t.status <> 'CLOSED'")
    Optional<SupportTicket> findOpenByCustomer(@Param("c") Long customerId);

    Optional<SupportTicket> findFirstByCustomerIdOrderByIdDesc(Long customerId);

    @Query("select t from SupportTicket t where t.assignedStaffId = :s and t.status = 'ACTIVE'")
    Optional<SupportTicket> findActiveByStaff(@Param("s") Long staffId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from SupportTicket t where t.status = 'WAITING' order by t.createdAt, t.id")
    List<SupportTicket> lockWaiting();

    @Query("select count(t) from SupportTicket t where t.status = 'WAITING' and (t.createdAt < :at or (t.createdAt = :at and t.id < :id))")
    long countWaitingBefore(@Param("at") Instant at, @Param("id") Long id);

    long countByStatus(String status);

    @Query("select t from SupportTicket t where t.status = 'ACTIVE'")
    List<SupportTicket> findActive();

    @Query("select t from SupportTicket t where t.orderId = :o and t.status = 'CLOSED' and t.id <> :id order by t.closedAt desc")
    List<SupportTicket> findClosedForOrder(@Param("o") Long orderId, @Param("id") Long exceptId);
}
