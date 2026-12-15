package az.freight.repository;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import az.freight.entity.Customer;
import az.freight.enums.CustomerStatus;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface CustomerRepository extends JpaRepository<Customer, Long> {
    Optional<Customer> findByPhone(String phone);

    boolean existsByPhone(String phone);

    /** E-poçt həmişə kiçik hərflə saxlanılır (V104). */
    Optional<Customer> findByEmail(String email);

    boolean existsByTaxId(String taxId);

    Optional<Customer> findByTaxId(String taxId);

    Page<Customer> findByStatus(CustomerStatus status, Pageable pageable);

    long countByStatus(CustomerStatus status);

    // ---- Uğursuz giriş sayğacı: atomik, versiyanı artırmır (LoginCounter)

    @Transactional
    @Modifying
    @Query("update Customer c set c.failedAttempts = c.failedAttempts + 1 where c.id = :id")
    int incrementFailedAttempts(@Param("id") Long id);

    @Transactional
    @Modifying
    @Query("update Customer c set c.lockedUntil = :until, c.failedAttempts = 0 where c.id = :id and c.failedAttempts >= :max")
    int lockIfReached(@Param("id") Long id, @Param("max") int max, @Param("until") java.time.Instant until);

    @Transactional
    @Modifying
    @Query("update Customer c set c.failedAttempts = 0, c.lockedUntil = null where c.id = :id "
            + "and (c.failedAttempts <> 0 or c.lockedUntil is not null)")
    int resetFailedAttempts(@Param("id") Long id);
}
