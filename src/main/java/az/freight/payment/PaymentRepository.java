package az.freight.payment;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    /** Callback eyni anda iki dəfə gəlsə də ödəniş bir dəfə qeyd olunsun. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.reference = :ref")
    Optional<Payment> lockByReference(@Param("ref") String reference);

    Optional<Payment> findByReference(String reference);

    List<Payment> findByOrderIdOrderByIdDesc(Long orderId);
}
