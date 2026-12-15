package az.freight.repository;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import az.freight.entity.Driver;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface DriverRepository extends JpaRepository<Driver, Long> {
    Optional<Driver> findByPhone(String phone);

    boolean existsByPhone(String phone);

    /** E-poçt həmişə kiçik hərflə saxlanılır (V104). */
    Optional<Driver> findByEmail(String email);

    /** Maşına bağlı aktiv sürücü. */
    Optional<Driver> findFirstByTruckIdAndActiveTrue(Long truckId);

    boolean existsByTruckIdAndActiveTrue(Long truckId);

    java.util.List<Driver> findByTruckIdInAndActiveTrue(java.util.Collection<Long> truckIds);

    boolean existsByNationalId(String nationalId);

    boolean existsByLicenseNumber(String licenseNumber);

    /** Redaktədə: FİN və ya vəsiqə başqa sürücüyə aiddirmi (DB-də unikal index də var, V103). */
    boolean existsByNationalIdAndIdNot(String nationalId, Long id);

    boolean existsByLicenseNumberAndIdNot(String licenseNumber, Long id);

    Page<Driver> findAll(Pageable pageable);

    // ---- Uğursuz giriş sayğacı: atomik, versiyanı artırmır (LoginCounter)

    @Transactional
    @Modifying
    @Query("update Driver d set d.failedAttempts = d.failedAttempts + 1 where d.id = :id")
    int incrementFailedAttempts(@Param("id") Long id);

    @Transactional
    @Modifying
    @Query("update Driver d set d.lockedUntil = :until, d.failedAttempts = 0 where d.id = :id and d.failedAttempts >= :max")
    int lockIfReached(@Param("id") Long id, @Param("max") int max, @Param("until") java.time.Instant until);

    @Transactional
    @Modifying
    @Query("update Driver d set d.failedAttempts = 0, d.lockedUntil = null where d.id = :id "
            + "and (d.failedAttempts <> 0 or d.lockedUntil is not null)")
    int resetFailedAttempts(@Param("id") Long id);
}
